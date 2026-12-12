package com.hieu.edurepo.assistant.retrieval;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Pattern;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.apache.poi.xwpf.usermodel.*;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xslf.usermodel.XSLFTextShape;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

/**
 * Đọc PDF/DOCX trong JVM con, không dùng network, database hay Spring context.
 * PDF giữ trang vật lý bắt đầu từ 1 và trích xuất tọa độ vật lý (bounding box)
 * trực tiếp từ PDFBox TextPosition để phục vụ highlight chính xác.
 * DOCX giữ heading/đoạn/bảng nhưng không tự tạo số trang.
 * File scan, mã hóa hoặc không đọc được phải báo lỗi rõ ràng.
 */
public final class DocumentTextExtractor {
    private static final Pattern TXT_PARAGRAPH_PATTERN = Pattern.compile("(?s)\\S.*?(?=\\n\\n+|\\z)");
    public record TextSpan(int start, int end, double x, double y, double width, double height, int lineIndex) {}
    public record Block(Integer page, String section, String text, long startOffset, long endOffset,
                        Integer paragraphNumber, Integer tableIndex, Integer startLine, Integer endLine,
                        String locationType, Double pageWidth, Double pageHeight, Integer blockIndex,
                        List<TextSpan> spans) {
        public Block(Integer page, String section, String text, long startOffset, long endOffset,
                     Integer paragraphNumber, Integer tableIndex, Integer startLine, Integer endLine,
                     String locationType) {
            this(page, section, text, startOffset, endOffset, paragraphNumber, tableIndex, startLine, endLine,
                    locationType, null, null, null, List.of());
        }
        public Block(Integer page,String section,String text) {
            this(page,section,text,-1,-1,null,null,null,null,page==null?"UNKNOWN":"PAGE",null,null,null,List.of());
        }
    }
    public record PageExtraction(String text, List<TextSpan> spans) {
        public static PageExtraction empty() {
            return new PageExtraction("", List.of());
        }
    }
    public record Extracted(List<Block> blocks, boolean partial) {}

    public static PageExtraction extractSinglePdfPage(PDDocument pdf, int page, double pageWidth, double pageHeight) throws IOException {
        var stripper = new PositionAwarePdfStripper(pageWidth, pageHeight);
        stripper.setStartPage(page);
        stripper.setEndPage(page);
        stripper.getText(pdf);
        var pageContent = stripper.build();
        return new PageExtraction(pageContent.text(), pageContent.spans());
    }
    public static Extracted extract(Path path, String name, int maxPages, int maxChars) throws IOException {
        // Hàm này không được nhận URL hoặc path từ client; caller chỉ truyền file
        // đã được FileStorageService kiểm tra và resolve trong vùng upload.
        var blocks=new ArrayList<Block>();
        int total=0;
        boolean partial=false;
        String extension=name.toLowerCase(Locale.ROOT);
        if(extension.endsWith(".pdf")) {
            try(var pdf=Loader.loadPDF(path.toFile())) {
                if(pdf.isEncrypted()) {
                    throw new IOException("ENCRYPTED");
                }
                int pageCount=pdf.getNumberOfPages();
                int processPages=Math.min(pageCount,maxPages);
                if(pageCount>maxPages) partial=true;
                for(int page=1;page<=processPages;page++) {
                    PDPage pdPage=pdf.getPage(page-1);
                    PDRectangle cropBox=pdPage.getCropBox();
                    int rotation=Math.floorMod(pdPage.getRotation(),360);
                    boolean swapped=rotation==90 || rotation==270;
                    double pageWidth=swapped?cropBox.getHeight():cropBox.getWidth();
                    double pageHeight=swapped?cropBox.getWidth():cropBox.getHeight();
                    if(pageWidth<=0 || pageHeight<=0) { pageWidth=595.0; pageHeight=842.0; }
                    var stripper=new PositionAwarePdfStripper(pageWidth,pageHeight);
                    stripper.setStartPage(page);
                    stripper.setEndPage(page);
                    stripper.getText(pdf);
                    var pageContent=stripper.build();
                    String text=pageContent.text();
                    if(text.length()<20) {partial=true; continue;}
                    if(total+text.length()>maxChars) {
                        int remaining=maxChars-total;
                        if(remaining>=20) {
                            var truncated=pageContent.truncate(remaining);
                            blocks.add(new Block(page,"Trang "+page,truncated.text(),-1,-1,null,null,null,null,
                                "PAGE",pageWidth,pageHeight,blocks.size(),truncated.spans()));
                        }
                        partial=true;
                        break;
                    }
                    total+=text.length();
                    blocks.add(new Block(page,"Trang "+page,text,-1,-1,null,null,null,null,
                        "PAGE",pageWidth,pageHeight,blocks.size(),pageContent.spans()));
                }
            } catch(org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException e) {
                throw new IOException("ENCRYPTED");
            }
        } else if(extension.endsWith(".docx")) {
            try(var input=Files.newInputStream(path); var doc=new XWPFDocument(input)) {
                int paragraph=0, tableIndex=0; String heading="";
                for(var element:doc.getBodyElements()) {
                    String text; String section;
                    if(element instanceof XWPFParagraph p) {
                        paragraph++;
                        text=clean(p.getText());
                        if(p.getStyle()!=null && p.getStyle().toLowerCase(Locale.ROOT).startsWith("heading")) heading=text;
                        section=(heading.isBlank()?"":heading+" · ")+"Đoạn "+paragraph;
                    } else if(element instanceof XWPFTable table) {
                        paragraph++; tableIndex++;
                        var out=new StringBuilder();
                        for(var row:table.getRows()) {
                            for(var cell:row.getTableCells()) out.append(cell.getText()).append(" | ");
                            out.append('\n');
                        }
                        text=clean(out.toString()); section=(heading.isBlank()?"":heading+" · ")+"Bảng "+paragraph;
                    } else continue;
                    if(text.isBlank()) continue;
                    total+=text.length();
                    if(total>maxChars) throw new IOException("TEXT_LIMIT");
                    blocks.add(block(null,section.substring(0,Math.min(255,section.length())),text,
                        paragraph,element instanceof XWPFTable?tableIndex:null,null,null,"PARAGRAPH"));
                }
            }
        } else if(extension.endsWith(".txt")) {
            String content;
            byte[] bytes=Files.readAllBytes(path);
            if(bytes.length>=2 && ((bytes[0]==(byte)0xff && bytes[1]==(byte)0xfe)
                    || (bytes[0]==(byte)0xfe && bytes[1]==(byte)0xff))) {
                content=new String(bytes,StandardCharsets.UTF_16);
            } else {
                try {
                    content = StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString();
                } catch(java.nio.charset.CharacterCodingException e) {
                    content = new String(bytes, StandardCharsets.ISO_8859_1);
                }
            }
            if(content.startsWith("\uFEFF")) content=content.substring(1);
            String cleaned = clean(content);
            if(!cleaned.isBlank()) {
                var matcher=TXT_PARAGRAPH_PATTERN.matcher(cleaned);
                int pNum = 0;
                while(matcher.find()) {
                    pNum++;
                    String t = clean(matcher.group());
                    if(t.isBlank()) continue;
                    int startLine=1+(int)cleaned.substring(0,matcher.start()).chars().filter(ch->ch=='\n').count();
                    if(total + t.length() > maxChars) {
                        int remaining = maxChars - total;
                        if(remaining >= 20) {
                            String cut = t.substring(0, remaining);
                            int endLine=startLine+(int)cut.chars().filter(ch->ch=='\n').count();
                            blocks.add(block(null,"Đoạn "+pNum,cut,pNum,null,startLine,endLine,"LINE"));
                        }
                        partial=true;
                        break;
                    }
                    total += t.length();
                    int endLine=startLine+(int)t.chars().filter(ch->ch=='\n').count();
                    blocks.add(block(null,"Đoạn "+pNum,t,pNum,null,startLine,endLine,"LINE"));
                }
            }
        } else if(extension.endsWith(".pptx")) {
            try(var input = Files.newInputStream(path); var ppt = new XMLSlideShow(input)) {
                int slideNum = 0;
                for(var slide : ppt.getSlides()) {
                    slideNum++;
                    var sb = new StringBuilder();
                    for(var shape : slide.getShapes()) {
                        if(shape instanceof XSLFTextShape ts) {
                            sb.append(ts.getText()).append("\n");
                        }
                    }
                    String text = clean(sb.toString());
                    if(text.isBlank()) continue;
                    String section = "Slide "+slideNum+(slide.getTitle()!=null?" · "+slide.getTitle():"");
                    section = section.substring(0, Math.min(255, section.length()));
                    if(total + text.length() > maxChars) {
                        int remaining = maxChars - total;
                        if(remaining >= 20) {
                            blocks.add(block(null,section,text.substring(0, remaining),null,null,null,null,"SECTION"));
                        }
                        partial = true;
                        break;
                    }
                    total += text.length();
                    blocks.add(block(null,section,text,
                        null,null,null,null,"SECTION"));
                }
            }
        } else if(extension.endsWith(".xlsx")) {
            try(var input = Files.newInputStream(path); var workbook = new XSSFWorkbook(input)) {
                for(int s = 0; s < workbook.getNumberOfSheets(); s++) {
                    var sheet = workbook.getSheetAt(s);
                    var sb = new StringBuilder();
                    for(var row : sheet) {
                        for(var cell : row) {
                            sb.append(cell.toString()).append(" | ");
                        }
                        sb.append("\n");
                    }
                    String text = clean(sb.toString());
                    if(text.isBlank()) continue;
                    String section = "Sheet: "+sheet.getSheetName();
                    section = section.substring(0, Math.min(255, section.length()));
                    if(total + text.length() > maxChars) {
                        int remaining = maxChars - total;
                        if(remaining >= 20) {
                            blocks.add(block(null,section,text.substring(0, remaining),null,null,null,null,"SECTION"));
                        }
                        partial = true;
                        break;
                    }
                    total += text.length();
                    blocks.add(block(null,section,text,null,null,null,null,"SECTION"));
                }
            }
        } else throw new IOException("UNSUPPORTED_FORMAT");
        if(blocks.isEmpty()) throw new IOException("NO_TEXT_OCR_REQUIRED");
        return new Extracted(positioned(blocks),partial);
    }
    private static Block block(Integer page,String section,String text,Integer paragraph,Integer table,
                               Integer startLine,Integer endLine,String type) {
        return new Block(page,section,text,-1,-1,paragraph,table,startLine,endLine,type);
    }
    private static List<Block> positioned(List<Block> blocks) {
        var result=new ArrayList<Block>(); long cursor=0;
        for(int idx=0;idx<blocks.size();idx++) {
            Block b=blocks.get(idx);
            long start=cursor,end=start+b.text().length();
            Integer bIdx=b.blockIndex()!=null?b.blockIndex():idx;
            result.add(new Block(b.page(),b.section(),b.text(),start,end,b.paragraphNumber(),b.tableIndex(),
                b.startLine(),b.endLine(),b.locationType(),b.pageWidth(),b.pageHeight(),bIdx,
                b.spans()==null?List.of():b.spans()));
            cursor=end+2; // Canonical extracted document joins blocks with two newlines.
        }
        return List.copyOf(result);
    }
    private static final Pattern PAGE_NOISE_LINE = Pattern.compile(
            "(?im)^\\s*(?:(?:page|trang)\\s+\\d+(?:\\s*(?:/|of|trên)\\s*\\d+)?|[-–—|]\\s*\\d{1,4}\\s*[-–—|])\\s*$");

    private static String clean(String text) {
        return stripNoiseLines(text);
    }

    /** Safely removes null/replacement/zero-width artifacts and standalone page-number noise lines. */
    public static String stripNoiseLines(String text) {
        if (text == null) return "";
        String normalized = text
                .replace("\u0000", "")
                .replace("\u200B", "")
                .replace("\uFEFF", "")
                .replace("\uFFFD", "")
                .replace("\r\n", "\n")
                .replace('\r', '\n');
        normalized = PAGE_NOISE_LINE.matcher(normalized).replaceAll("");
        normalized = normalized.replaceAll("\\n{3,}", "\n\n");
        return normalized.strip();
    }

    private record CharPos(double x, double y, double width, double height, int lineIndex) {}
    private record PageContent(String text, List<TextSpan> spans) {
        PageContent truncate(int limit) {
            String cut=text.substring(0,Math.min(limit,text.length()));
            var kept=new ArrayList<TextSpan>();
            for(TextSpan s:spans) {
                if(s.start()>=cut.length()) break;
                int end=Math.min(s.end(),cut.length());
                if(end>s.start()) kept.add(new TextSpan(s.start(),end,s.x(),s.y(),s.width(),s.height(),s.lineIndex()));
            }
            return new PageContent(cut,List.copyOf(kept));
        }
    }

    private static final class PositionAwarePdfStripper extends PDFTextStripper {
        private final double pageWidth;
        private final double pageHeight;
        private final StringBuilder rawText=new StringBuilder();
        private final List<CharPos> rawBoxes=new ArrayList<>();
        private int lineIndex=0;

        PositionAwarePdfStripper(double pageWidth, double pageHeight) {
            this.pageWidth=pageWidth;
            this.pageHeight=pageHeight;
            setSortByPosition(true);
            setLineSeparator("\n");
            setWordSeparator(" ");
            setParagraphStart("");
            setParagraphEnd("");
            setArticleStart("");
            setArticleEnd("");
            setPageStart("");
            setPageEnd("");
        }

        @Override
        protected void writeString(String text, List<TextPosition> textPositions) throws IOException {
            if(textPositions==null || textPositions.isEmpty()) return;
            for(TextPosition tp:textPositions) {
                String unicode=tp.getUnicode();
                if(unicode==null || unicode.isEmpty()) continue;
                boolean blank=unicode.isBlank();
                CharPos box=null;
                if(!blank) {
                    double fontSize=tp.getFontSizeInPt()>0?tp.getFontSizeInPt():10.0;
                    double glyphH=Math.max(tp.getHeightDir(),fontSize*0.85);
                    if(!Double.isFinite(glyphH) || glyphH<=0.5) glyphH=10.0;
                    double x=tp.getXDirAdj();
                    double w=tp.getWidthDirAdj();
                    double baselineY=tp.getYDirAdj();
                    if(!Double.isFinite(x)) x=0;
                    if(!Double.isFinite(w) || w<=0.5) w=Math.max(1.0,fontSize*0.45);
                    if(!Double.isFinite(baselineY)) baselineY=glyphH;
                    double clampedX=Math.max(0.0,Math.min(pageWidth-0.5,x));
                    double clampedW=Math.max(0.5,Math.min(pageWidth-clampedX,w));
                    double topY=Math.max(0.0,Math.min(pageHeight-1.0,baselineY-glyphH*0.90));
                    double clampedH=Math.max(1.0,Math.min(pageHeight-topY,glyphH*1.18));
                    box=new CharPos(clampedX,topY,clampedW,clampedH,lineIndex);
                }
                for(int i=0;i<unicode.length();i++) {
                    rawText.append(unicode.charAt(i));
                    rawBoxes.add(box);
                }
            }
        }

        @Override
        protected void writeWordSeparator() throws IOException {
            rawText.append(' ');
            rawBoxes.add(null);
        }

        @Override
        protected void writeLineSeparator() throws IOException {
            rawText.append('\n');
            rawBoxes.add(null);
            lineIndex++;
        }

        PageContent build() {
            var filteredText=new StringBuilder(rawText.length());
            var filteredBoxes=new ArrayList<CharPos>(rawBoxes.size());
            for(int i=0;i<rawText.length();i++) {
                char c=rawText.charAt(i);
                if(c=='\u0000' || c=='\r') continue;
                filteredText.append(c);
                filteredBoxes.add(rawBoxes.get(i));
            }
            int start=0,end=filteredText.length();
            while(start<end && Character.isWhitespace(filteredText.charAt(start))) start++;
            while(end>start && Character.isWhitespace(filteredText.charAt(end-1))) end--;
            String cleanText=filteredText.substring(start,end);
            var cleanBoxes=filteredBoxes.subList(start,end);

            var spans=new ArrayList<TextSpan>();
            int runStart=-1,runLine=-1;
            double minX=0,minY=0,maxX=0,maxY=0;
            for(int i=0;i<cleanBoxes.size();i++) {
                CharPos p=cleanBoxes.get(i);
                if(p==null) {
                    if(runStart>=0) {
                        spans.add(new TextSpan(runStart,i,minX,minY,Math.max(0.5,maxX-minX),Math.max(1.0,maxY-minY),runLine));
                        runStart=-1;
                    }
                    continue;
                }
                if(runStart<0) {
                    runStart=i; runLine=p.lineIndex();
                    minX=p.x(); minY=p.y(); maxX=p.x()+p.width(); maxY=p.y()+p.height();
                } else if(p.lineIndex()==runLine) {
                    minX=Math.min(minX,p.x());
                    minY=Math.min(minY,p.y());
                    maxX=Math.max(maxX,p.x()+p.width());
                    maxY=Math.max(maxY,p.y()+p.height());
                } else {
                    spans.add(new TextSpan(runStart,i,minX,minY,Math.max(0.5,maxX-minX),Math.max(1.0,maxY-minY),runLine));
                    runStart=i; runLine=p.lineIndex();
                    minX=p.x(); minY=p.y(); maxX=p.x()+p.width(); maxY=p.y()+p.height();
                }
            }
            if(runStart>=0) {
                spans.add(new TextSpan(runStart,cleanBoxes.size(),minX,minY,Math.max(0.5,maxX-minX),Math.max(1.0,maxY-minY),runLine));
            }
            return new PageContent(cleanText,List.copyOf(spans));
        }
    }

    public static void main(String[] args) {
        try {
            var result=extract(Path.of(args[0]),args[1],Integer.parseInt(args[3]),Integer.parseInt(args[4]));
            try(var out=new DataOutputStream(Files.newOutputStream(Path.of(args[2])))) {
                out.writeBoolean(result.partial()); out.writeInt(result.blocks().size());
                for(var b:result.blocks()) {
                    out.writeInt(b.page()==null?0:b.page()); out.writeUTF(b.section());
                    out.writeLong(b.startOffset());out.writeLong(b.endOffset());
                    out.writeInt(b.paragraphNumber()==null?0:b.paragraphNumber());
                    out.writeInt(b.tableIndex()==null?0:b.tableIndex());
                    out.writeInt(b.startLine()==null?0:b.startLine());out.writeInt(b.endLine()==null?0:b.endLine());
                    out.writeUTF(b.locationType());
                    out.writeDouble(b.pageWidth()==null?0.0:b.pageWidth());
                    out.writeDouble(b.pageHeight()==null?0.0:b.pageHeight());
                    out.writeInt(b.blockIndex()==null?-1:b.blockIndex());
                    List<TextSpan> spans=b.spans()==null?List.of():b.spans();
                    out.writeInt(spans.size());
                    for(TextSpan s:spans) {
                        out.writeInt(s.start()); out.writeInt(s.end());
                        out.writeDouble(s.x()); out.writeDouble(s.y());
                        out.writeDouble(s.width()); out.writeDouble(s.height());
                        out.writeInt(s.lineIndex());
                    }
                    byte[] bytes=b.text().getBytes(StandardCharsets.UTF_8);
                    out.writeInt(bytes.length); out.write(bytes);
                }
            }
        } catch(Exception e) {
            String code=e.getMessage();
            Set<String> safe=Set.of(
                "ENCRYPTED","PASSWORD_PROTECTED","TOO_MANY_PAGES","TEXT_LIMIT",
                "UNSUPPORTED_FORMAT","NO_TEXT_OCR_REQUIRED","PDF_SCAN_ONLY",
                "EMPTY_CONTENT","CORRUPTED_FILE","EXTRACTION_FAILED","FILE_TOO_LARGE","FILE_NOT_FOUND"
            );
            String mapped=safe.contains(code==null?"":code)?code:"EXTRACTION_FAILED";
            try {Files.writeString(Path.of(args[2]),mapped);}
            catch(IOException ignored) {}
            System.exit(2);
        }
    }
}
