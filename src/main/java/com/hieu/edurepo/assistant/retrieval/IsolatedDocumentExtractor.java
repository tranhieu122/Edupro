package com.hieu.edurepo.assistant.retrieval;

import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.model.AssistantFailure;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.springframework.stereotype.Component;
import com.hieu.edurepo.service.FileStorageService;
import static com.hieu.edurepo.assistant.dto.AssistantData.*;

/**
 * Chạy parser trong JVM con có giới hạn heap và timeout.
 * Nếu parser treo hoặc lỗi, process bị dừng và job nhận mã lỗi để retry/fail.
 * Parser không được thừa hưởng API key, password hay quyền database của app.
 */
@Component
public class IsolatedDocumentExtractor {
    private final FileStorageService storage;
    private final AssistantProperties properties;
    public IsolatedDocumentExtractor(FileStorageService storage,AssistantProperties properties) {
        this.storage=storage; this.properties=properties;
    }
    public DocumentTextExtractor.Extracted extract(Index index) {
        Path result=null;
        Process process=null;
        try {
            Path input=storage.load(index.filePath()).getFile().toPath();
            if(Files.size(input)>properties.getMaxFileBytes()) throw failure("FILE_TOO_LARGE");
            result=Files.createTempFile("edurepo-extract-",".bin");
            String javaExecutable=Path.of(System.getProperty("java.home"),"bin","java.exe").toString();
            if(!Files.exists(Path.of(javaExecutable))) javaExecutable=Path.of(System.getProperty("java.home"),"bin","java").toString();
            String classpath=System.getProperty("surefire.test.class.path",System.getProperty("java.class.path"));
            var command=new ArrayList<>(List.of(javaExecutable,"-Xmx256m","-Dfile.encoding=UTF-8"));
            boolean bootJar=classpath.endsWith(".jar") && !classpath.contains(File.pathSeparator);
            if(bootJar) command.add("-Dloader.main="+DocumentTextExtractor.class.getName());
            command.addAll(List.of("-cp",classpath,bootJar?"org.springframework.boot.loader.launch.PropertiesLauncher":DocumentTextExtractor.class.getName(),
                input.toAbsolutePath().toString(),index.fileName(),result.toString(),
                Integer.toString(properties.getMaxPages()),Integer.toString(properties.getMaxExtractedChars())));
            var builder=new ProcessBuilder(command).redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD);
            // The parser process does not need API/database credentials.
            builder.environment().keySet().removeIf(k->k.matches("(?i).*(KEY|TOKEN|SECRET|PASSWORD).*"));
            process=builder.start();
            if(!process.waitFor(properties.getExtractionSeconds(),TimeUnit.SECONDS)) throw failure("EXTRACTION_TIMEOUT");
            if(process.exitValue()!=0) {
                String code=Files.size(result)<100?Files.readString(result):"INVALID_FILE";
                throw failure(code.matches("[A-Z_]{3,60}")?code:"INVALID_FILE");
            }
            if(Files.size(result)>properties.getMaxExtractedChars()*16L+4_000_000L) throw failure("TEXT_LIMIT");
            try(var in=new DataInputStream(Files.newInputStream(result))) {
                boolean partial=in.readBoolean(); int count=in.readInt();
                if(count<1 || count>properties.getMaxExtractedChars()) throw failure("INVALID_FILE");
                var blocks=new ArrayList<DocumentTextExtractor.Block>();
                long total=0;
                for(int i=0;i<count;i++) {
                    int page=in.readInt(); String section=in.readUTF();
                    long start=in.readLong(),end=in.readLong();
                    int paragraph=in.readInt(),table=in.readInt(),startLine=in.readInt(),endLine=in.readInt();
                    String locationType=in.readUTF();
                    double pageWidth=in.readDouble(),pageHeight=in.readDouble();
                    int blockIndex=in.readInt();
                    int spanCount=in.readInt();
                    if(spanCount<0 || spanCount>properties.getMaxExtractedChars()) throw failure("TEXT_LIMIT");
                    var spans=new ArrayList<DocumentTextExtractor.TextSpan>(spanCount);
                    for(int s=0;s<spanCount;s++) {
                        spans.add(new DocumentTextExtractor.TextSpan(
                            in.readInt(),in.readInt(),in.readDouble(),in.readDouble(),
                            in.readDouble(),in.readDouble(),in.readInt()));
                    }
                    int size=in.readInt();
                    if(size<0 || size>properties.getMaxExtractedChars()*4L) throw failure("TEXT_LIMIT");
                    byte[] bytes=in.readNBytes(size);
                    if(bytes.length!=size) throw failure("INVALID_FILE");
                    String text=new String(bytes,java.nio.charset.StandardCharsets.UTF_8);
                    total+=text.length(); if(total>properties.getMaxExtractedChars()) throw failure("TEXT_LIMIT");
                    blocks.add(new DocumentTextExtractor.Block(page==0?null:page,section,text,start,end,
                        paragraph==0?null:paragraph,table==0?null:table,startLine==0?null:startLine,
                        endLine==0?null:endLine,locationType,
                        pageWidth>0?pageWidth:null,pageHeight>0?pageHeight:null,
                        blockIndex>=0?blockIndex:null,List.copyOf(spans)));
                }
                return new DocumentTextExtractor.Extracted(List.copyOf(blocks),partial);
            }
        } catch(AssistantFailure e) {throw e;}
        catch(InterruptedException e) {Thread.currentThread().interrupt(); throw failure("EXTRACTION_INTERRUPTED");}
        catch(IOException e) {throw failure("FILE_UNAVAILABLE");}
        finally {
            if(process!=null && process.isAlive()) {process.destroyForcibly(); try {process.waitFor(5,TimeUnit.SECONDS);} catch(InterruptedException e){Thread.currentThread().interrupt();}}
            if(result!=null) try {Files.deleteIfExists(result);} catch(IOException ignored) {}
        }
    }
    private static AssistantFailure failure(String code) {return new AssistantFailure(409,code,"Không thể xử lý tài liệu ("+code+").");}
}
