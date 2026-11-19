package com.hieu.edurepo.assistant;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.xwpf.usermodel.*;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xslf.usermodel.XSLFTextShape;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

/**
 * Đọc PDF/DOCX trong JVM con, không dùng network, database hay Spring context.
 * PDF giữ trang vật lý bắt đầu từ 1. DOCX giữ heading/đoạn/bảng nhưng không
 * tự tạo số trang. File scan, mã hóa hoặc không đọc được phải báo lỗi rõ ràng.
 */
public final class DocumentTextExtractor {
    public record Block(Integer page, String section, String text) {}
    public record Extracted(List<Block> blocks, boolean partial) {}
    public static Extracted extract(Path path, String name, int maxPages, int maxChars) throws IOException {
        // Hàm này không được nhận URL hoặc path từ client; caller chỉ truyền file
        // đã được FileStorageService kiểm tra và resolve trong vùng upload.
        var blocks=new ArrayList<Block>();
        int total=0;
        boolean partial=false;
        String extension=name.toLowerCase(Locale.ROOT);
        if(extension.endsWith(".pdf")) {
            try(var pdf=Loader.loadPDF(path.toFile())) {
                if(pdf.isEncrypted()) throw new IOException("ENCRYPTED");
                if(pdf.getNumberOfPages()>maxPages) partial=true;
                var stripper=new PDFTextStripper();
                stripper.setSortByPosition(true);
                for(int page=1;page<=Math.min(pdf.getNumberOfPages(),maxPages);page++) {
                    stripper.setStartPage(page); stripper.setEndPage(page);
                    String text=clean(stripper.getText(pdf));
                    if(text.length()<20) {partial=true; continue;}
                    if(total+text.length()>maxChars) {
                        int remaining=maxChars-total;
                        if(remaining>=20) blocks.add(new Block(page,"Trang "+page,text.substring(0,remaining)));
                        partial=true;
                        break;
                    }
                    total+=text.length();
                    blocks.add(new Block(page,"Trang "+page,text));
                }
            } catch(org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException e) {
                throw new IOException("ENCRYPTED");
            }
        } else if(extension.endsWith(".docx")) {
            try(var input=Files.newInputStream(path); var doc=new XWPFDocument(input)) {
                int paragraph=0; String heading="";
                for(var element:doc.getBodyElements()) {
                    String text; String section;
                    if(element instanceof XWPFParagraph p) {
                        paragraph++;
                        text=clean(p.getText());
                        if(p.getStyle()!=null && p.getStyle().toLowerCase(Locale.ROOT).startsWith("heading")) heading=text;
                        section=(heading.isBlank()?"":heading+" · ")+"Đoạn "+paragraph;
                    } else if(element instanceof XWPFTable table) {
                        paragraph++;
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
                    blocks.add(new Block(null,section.substring(0,Math.min(255,section.length())),text));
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
                String[] paragraphs = cleaned.split("\n\n+");
                int pNum = 0;
                for(String p : paragraphs) {
                    pNum++;
                    String t = clean(p);
                    if(t.isBlank()) continue;
                    total += t.length();
                    if(total > maxChars) { partial=true; break; }
                    blocks.add(new Block(null, "Đoạn " + pNum, t));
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
                    total += text.length();
                    if(total > maxChars) break;
                    blocks.add(new Block(slideNum, "Slide " + slideNum + (slide.getTitle() != null ? " · " + slide.getTitle() : ""), text));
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
                    total += text.length();
                    if(total > maxChars) break;
                    blocks.add(new Block(s + 1, "Sheet: " + sheet.getSheetName(), text));
                }
            }
        } else throw new IOException("UNSUPPORTED_FORMAT");
        if(blocks.isEmpty()) throw new IOException("NO_TEXT_OCR_REQUIRED");
        return new Extracted(List.copyOf(blocks),partial);
    }
    private static String clean(String text) {return text.replace("\u0000","").replace("\r\n","\n").strip();}
    public static void main(String[] args) {
        try {
            var result=extract(Path.of(args[0]),args[1],Integer.parseInt(args[3]),Integer.parseInt(args[4]));
            try(var out=new DataOutputStream(Files.newOutputStream(Path.of(args[2])))) {
                out.writeBoolean(result.partial()); out.writeInt(result.blocks().size());
                for(var b:result.blocks()) {
                    out.writeInt(b.page()==null?0:b.page()); out.writeUTF(b.section());
                    byte[] bytes=b.text().getBytes(java.nio.charset.StandardCharsets.UTF_8);
                    out.writeInt(bytes.length); out.write(bytes);
                }
            }
        } catch(Exception e) {
            String code=e.getMessage();
            Set<String> safe=Set.of("ENCRYPTED","TOO_MANY_PAGES","TEXT_LIMIT","UNSUPPORTED_FORMAT","NO_TEXT_OCR_REQUIRED");
            try {Files.writeString(Path.of(args[2]),safe.contains(code==null?"":code)?code:"INVALID_FILE");}
            catch(IOException ignored) {}
            System.exit(2);
        }
    }
}
