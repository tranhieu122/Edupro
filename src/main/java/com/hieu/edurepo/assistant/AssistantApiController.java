package com.hieu.edurepo.assistant;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.springframework.core.io.Resource;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import com.hieu.edurepo.security.CustomUserPrincipal;
import com.hieu.edurepo.service.FileStorageService;
import static com.hieu.edurepo.assistant.AssistantData.*;

/**
 * Các endpoint JSON của chatbot.
 * Owner luôn lấy từ CustomUserPrincipal, không lấy userId do client gửi lên.
 * Endpoint nguồn kiểm tra lại quyền sở hữu và phiên bản trước khi trả dữ liệu.
 */
@RestController
@Validated
public class AssistantApiController {
    private final ConversationService conversations;
    private final AssistantIndexService indexes;
    private final AssistantProperties properties;
    private final AssistantStore store;
    private final FileStorageService storage;
    private final PrivateChatService privateChat;
    private final GlobalChatService globalChat;
    private final DocumentRetrievalService retrieval;
    private final CatalogSearchService catalogSearchService;
    public AssistantApiController(ConversationService conversations,AssistantIndexService indexes,AssistantProperties properties,AssistantStore store,FileStorageService storage,PrivateChatService privateChat,GlobalChatService globalChat,DocumentRetrievalService retrieval,CatalogSearchService catalogSearchService){
        this.conversations=conversations;this.indexes=indexes;this.properties=properties;this.store=store;this.storage=storage;this.privateChat=privateChat;this.globalChat=globalChat;this.retrieval=retrieval;this.catalogSearchService=catalogSearchService;
    }
    private long owner(CustomUserPrincipal principal){if(principal==null) throw new AssistantFailure(401,"AUTH_REQUIRED","Bạn cần đăng nhập.");return principal.getId();}
    @GetMapping("/api/assistant/status")
    public Map<String,Object> status(){
        String providerName = "openai".equalsIgnoreCase(properties.getProvider()) ? "ChatGPT" : "Gemini";
        return Map.of("enabled",properties.isEnabled(),"configured",properties.ready(),"provider",providerName,"scope","DOCUMENT_CORPUS","retrieval",retrieval.runtimeMode());
    }
    @GetMapping("/api/assistant/documents")
    public List<Map<String,Object>> documents(@RequestParam(defaultValue="") @Size(max=100) String q,
                                              @RequestParam(defaultValue="false") boolean popular) {
        if(!properties.isEnabled()) throw new AssistantFailure(503,"DISABLED","Chatbot đang tắt.");
        String pattern="%"+q.replace("!","!!").replace("%","!%").replace("_","!_")+"%";
        String order = popular ? "order by view_count desc, updated_at desc, id" : "order by title,id";
        return store.query("select id,title,view_count from documents where status='PUBLISHED' and title like ? escape '!' " + order + " limit " + (popular ? "6" : "20"),
            (r,n)->Map.<String,Object>of("id",r.getLong("id"),"title",r.getString("title"),"viewCount",r.getLong("view_count")),pattern);
    }
    @PostMapping("/api/assistant/sessions")
    /** Tạo session gắn cố định với một tài liệu PUBLISHED. */
    public SessionView create(@AuthenticationPrincipal CustomUserPrincipal p,@RequestBody @Valid CreateSession request){
        store.update("update documents set view_count=view_count+1 where id=? and status='PUBLISHED'", request.documentId());
        return conversations.create(owner(p),request.documentId());
    }
    @GetMapping("/api/assistant/sessions")
    public Page<SessionView> sessions(@AuthenticationPrincipal CustomUserPrincipal p,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="") @Size(max=100) String q){return conversations.sessions(owner(p),page,q);}
    @GetMapping("/api/assistant/sessions/{id}")
    public SessionView session(@AuthenticationPrincipal CustomUserPrincipal p,@PathVariable String id){return conversations.session(owner(p),id);}
    @PatchMapping("/api/assistant/sessions/{id}")
    public void rename(@AuthenticationPrincipal CustomUserPrincipal p,@PathVariable String id,@RequestBody @Valid Rename request){conversations.rename(owner(p),id,request.title());}
    @DeleteMapping("/api/assistant/sessions/{id}")
    public void delete(@AuthenticationPrincipal CustomUserPrincipal p,@PathVariable String id){conversations.delete(owner(p),id);}
    @GetMapping("/api/assistant/sessions/{id}/messages")
    public Page<MessageView> messages(@AuthenticationPrincipal CustomUserPrincipal p,@PathVariable String id,@RequestParam(defaultValue="0") int page){return conversations.messages(owner(p),id,page);}
    @PostMapping("/api/assistant/sessions/{id}/messages")
    public Answer ask(@AuthenticationPrincipal CustomUserPrincipal p,@PathVariable String id,@RequestBody @Valid Ask request){return conversations.ask(owner(p),id,request);}
    @PostMapping(value="/api/assistant/private-files", consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    public PrivateFileView privateFile(@AuthenticationPrincipal CustomUserPrincipal p,@RequestPart("file") MultipartFile file){return privateChat.upload(owner(p),file);}
    @PostMapping("/api/assistant/private-files/{token}/messages")
    public Map<String,Object> privateAsk(@AuthenticationPrincipal CustomUserPrincipal p,@PathVariable String token,@RequestBody @Valid Ask request){
        var answer=privateChat.ask(owner(p),token,request);
        return Map.of("answer",answer.answer(),"status",answer.status(),"sources",List.of(),"scope",ChatScope.PRIVATE_FILE.name());
    }
    @PostMapping("/api/assistant/chat")
    public GlobalAnswer chat(@AuthenticationPrincipal CustomUserPrincipal p,@RequestBody @Valid Ask request){return globalChat.ask(owner(p),request);}
    @PostMapping("/api/assistant/ask")
    public com.hieu.edurepo.assistant.dto.DocumentSearchResponse askGeneral(
            @AuthenticationPrincipal CustomUserPrincipal p,@RequestBody @Valid Ask request) {
        // This endpoint is authenticated by SecurityConfig just like /chat. Passing owner=0
        // made RAG questions fail activeUser() even though the browser session was valid.
        var res = globalChat.ask(owner(p), request);
        return new com.hieu.edurepo.assistant.dto.DocumentSearchResponse(res.success(), res.intent(), res.source(), res.message(), res.documents(), res.total());
    }
    @GetMapping("/api/documents/search")
    public com.hieu.edurepo.assistant.dto.DocumentSearchResponse searchDocumentsApi(@RequestParam(defaultValue = "") String q, @RequestParam(defaultValue = "10") int limit) {
        return catalogSearchService.search(new com.hieu.edurepo.assistant.dto.DocumentSearchRequest(q, RoutingResult.CatalogSortType.SEARCH, limit, null, null), "CATALOG_SEARCH", null);
    }
    @GetMapping("/api/documents/latest")
    public com.hieu.edurepo.assistant.dto.DocumentSearchResponse latestDocumentsApi(@RequestParam(defaultValue = "10") int limit) {
        return catalogSearchService.search(new com.hieu.edurepo.assistant.dto.DocumentSearchRequest("", RoutingResult.CatalogSortType.LATEST, limit, null, null), "CATALOG_LATEST", null);
    }
    @GetMapping("/api/documents/most-viewed")
    public com.hieu.edurepo.assistant.dto.DocumentSearchResponse mostViewedDocumentsApi(@RequestParam(defaultValue = "10") int limit) {
        return catalogSearchService.search(new com.hieu.edurepo.assistant.dto.DocumentSearchRequest("", RoutingResult.CatalogSortType.MOST_VIEWED, limit, null, null), "CATALOG_MOST_VIEWED", null);
    }
    @GetMapping("/api/documents/most-downloaded")
    public com.hieu.edurepo.assistant.dto.DocumentSearchResponse mostDownloadedDocumentsApi(@RequestParam(defaultValue = "10") int limit) {
        return catalogSearchService.search(new com.hieu.edurepo.assistant.dto.DocumentSearchRequest("", RoutingResult.CatalogSortType.MOST_DOWNLOADED, limit, null, null), "CATALOG_MOST_DOWNLOADED", null);
    }
    @GetMapping("/api/documents/top-rated")
    public com.hieu.edurepo.assistant.dto.DocumentSearchResponse topRatedDocumentsApi(@RequestParam(defaultValue = "10") int limit) {
        return catalogSearchService.search(new com.hieu.edurepo.assistant.dto.DocumentSearchRequest("", RoutingResult.CatalogSortType.TOP_RATED, limit, null, null), "CATALOG_TOP_RATED", null);
    }
    @GetMapping("/api/assistant/messages/{id}/sources/{number}")
    public Source source(@AuthenticationPrincipal CustomUserPrincipal p,@PathVariable String id,@PathVariable int number){return conversations.source(owner(p),id,number);}
    @GetMapping("/api/assistant/messages/{id}/sources/{number}/file")
    public ResponseEntity<Resource> sourceFile(@AuthenticationPrincipal CustomUserPrincipal p,@PathVariable String id,@PathVariable int number) {
        var index=conversations.sourceIndex(owner(p),id,number);
        boolean pdf=index.fileName().toLowerCase(Locale.ROOT).endsWith(".pdf");
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .contentType(pdf?MediaType.APPLICATION_PDF:MediaType.APPLICATION_OCTET_STREAM)
            .header(HttpHeaders.CONTENT_DISPOSITION,(pdf?ContentDisposition.inline():ContentDisposition.attachment()).filename(index.fileName(),StandardCharsets.UTF_8).build().toString())
            .body(storage.load(index.filePath()));
    }
    @PostMapping("/api/assistant/messages/{id}/sources/{number}/translation")
    public Map<String,String> sourceTranslation(@AuthenticationPrincipal CustomUserPrincipal p,
            @PathVariable String id,@PathVariable int number) {
        return Map.of("translation", conversations.translateSource(owner(p),id,number));
    }
    @PostMapping("/api/assistant/messages/{id}/feedback")
    public void feedback(@AuthenticationPrincipal CustomUserPrincipal p,@PathVariable String id,@RequestBody @Valid Feedback request){conversations.feedback(owner(p),id,request.rating());}
    @GetMapping("/api/assistant/documents/{id}/index-status")
    public IndexStatus indexStatus(@PathVariable long id){return indexes.status(id);}
    @PostMapping("/api/admin/assistant/documents/{id}/reindex")
    public IndexStatus reindex(@PathVariable long id){var index=indexes.enqueue(id,true);return new IndexStatus(index.status(),index.errorCode(),index.chunkCount(),index.partialContent(),AssistantIndexService.retrievalMode(index));}
}
