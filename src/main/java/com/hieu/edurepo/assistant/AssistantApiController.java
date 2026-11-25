package com.hieu.edurepo.assistant;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.springframework.core.io.Resource;
import org.springframework.http.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import com.hieu.edurepo.security.CustomUserPrincipal;
import com.hieu.edurepo.service.FileStorageService;
import com.hieu.edurepo.service.AuditLogService;
import com.hieu.edurepo.enums.*;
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
    private final AuditLogService auditLogs;
    private final AdminAssistantQueryService adminInventoryService;
    public AssistantApiController(ConversationService conversations,AssistantIndexService indexes,AssistantProperties properties,AssistantStore store,FileStorageService storage,PrivateChatService privateChat,GlobalChatService globalChat,DocumentRetrievalService retrieval,CatalogSearchService catalogSearchService,AuditLogService auditLogs,AdminAssistantQueryService adminInventoryService){
        this.conversations=conversations;this.indexes=indexes;this.properties=properties;this.store=store;this.storage=storage;this.privateChat=privateChat;this.globalChat=globalChat;this.retrieval=retrieval;this.catalogSearchService=catalogSearchService;this.auditLogs=auditLogs;this.adminInventoryService=adminInventoryService;
    }
    private long owner(CustomUserPrincipal principal){if(principal==null) throw new AssistantFailure(401,"AUTH_REQUIRED","Bạn cần đăng nhập.");return principal.getId();}
    @GetMapping("/api/assistant/client-status")
    public Map<String,Object> clientStatus(){
        return Map.of("enabled",properties.isEnabled(),"configured",properties.ready(),
            "provider","OpenAI","mcpEnabled",properties.getMcp().isEnabled());
    }
    @GetMapping("/api/assistant/status")
    public Map<String,Object> status(){
        boolean embeddingConfigured=properties.isEmbeddingEnabled() && properties.ready()
            && !properties.getEmbeddingModel().isBlank() && properties.getEmbeddingDimensions()>0;
        String runtimeRetrieval=retrieval.runtimeMode();
        String embeddingStatus;
        if(!properties.isEmbeddingEnabled()) embeddingStatus="DISABLED";
        else if(!embeddingConfigured) embeddingStatus="NOT_CONFIGURED";
        else if("KEYWORD_FALLBACK".equals(runtimeRetrieval)) embeddingStatus="KEYWORD_FALLBACK";
        else embeddingStatus="READY";
        IndexCorpusSummary indexSummary=indexes.corpusSummary();
        return Map.ofEntries(
            Map.entry("enabled",properties.isEnabled()),Map.entry("configured",properties.ready()),
            Map.entry("provider","OpenAI"),Map.entry("chatModel",properties.getOpenAiModel()),
            Map.entry("scope","DOCUMENT_CORPUS"),Map.entry("retrievalMode",runtimeRetrieval),
            Map.entry("configuredRetrievalMode",properties.getRetrievalMode()),
            Map.entry("keywordWeight",properties.getKeywordWeight()),
            Map.entry("semanticWeight",properties.getSemanticWeight()),
            Map.entry("embeddingEnabled",properties.isEmbeddingEnabled()),
            Map.entry("embeddingConfigured",embeddingConfigured),
            Map.entry("embeddingModel",properties.getEmbeddingModel()),
            Map.entry("embeddingDimensions",properties.getEmbeddingDimensions()),
            Map.entry("embeddingStatus",embeddingStatus),
            Map.entry("compatibleHybridDocuments",indexSummary.hybridReady()),
            Map.entry("keywordFallbackDocuments",indexSummary.keywordFallback()),
            Map.entry("mcpEnabled",properties.getMcp().isEnabled()),
            Map.entry("indexStatus",indexSummary.status()),
            Map.entry("indexAlgorithm",indexSummary.algorithm()),
            Map.entry("indexSummary",indexSummary));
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
        long ownerId=owner(p);
        conversations.consumeStandalone(ownerId);
        boolean autoPublished=PrivateChatService.isPublishCommand(request.question());
        var answer=privateChat.ask(ownerId,token,request);
        return Map.of("answer",answer.answer(),"status",answer.status(),"sources",List.of(),"scope",ChatScope.PRIVATE_FILE.name(),"autoPublished",autoPublished);
    }
    @PostMapping("/api/assistant/private-files/{token}/publish")
    @PreAuthorize("hasRole('ADMIN')")
    public PrivateChatService.PublishedDocumentResult publishPrivateFile(
            @AuthenticationPrincipal CustomUserPrincipal p,
            @PathVariable String token,
            @RequestBody(required = false) Map<String, String> body) {
        long ownerId = owner(p);
        conversations.consumeStandalone(ownerId);
        String instruction = body != null ? body.getOrDefault("instruction", "") : "";
        return privateChat.publishToRepository(ownerId, token, instruction);
    }
    @PostMapping("/api/assistant/chat")
    public GlobalAnswer chat(@AuthenticationPrincipal CustomUserPrincipal p,@RequestBody @Valid Ask request){return globalChat.ask(owner(p),request);}
    @PostMapping("/api/assistant/ask")
    public com.hieu.edurepo.assistant.dto.DocumentSearchResponse askGeneral(
            @AuthenticationPrincipal CustomUserPrincipal p,@RequestBody @Valid Ask request) {
        // This endpoint is authenticated by SecurityConfig just like /chat. Passing owner=0
        // made RAG questions fail activeUser() even though the browser session was valid.
        var res = globalChat.ask(owner(p), request);
        boolean llmCalled = "openai".equalsIgnoreCase(res.provider())
                || "openai".equalsIgnoreCase(res.source());
        String scope = res.scope() != null && !res.scope().isBlank() ? res.scope() : ChatScope.GLOBAL.name();
        return new com.hieu.edurepo.assistant.dto.DocumentSearchResponse(
                res.success(), res.intent(), scope, res.source(), llmCalled, "", res.message(), res.documents(), res.total());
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
    public void feedback(@AuthenticationPrincipal CustomUserPrincipal p,@PathVariable String id,@RequestBody @Valid Feedback request){
        conversations.feedback(owner(p),id,request.rating());
        auditLogs.record(AuditAction.ASSISTANT_FEEDBACK_SUBMITTED,AuditTargetType.ASSISTANT_MESSAGE,null,
            "Đã ghi nhận feedback chatbot: "+request.rating(),AuditResult.SUCCESS);
    }
    @GetMapping("/api/assistant/documents/{id}/index-status")
    public IndexStatus indexStatus(@PathVariable long id){return indexes.status(id);}
    @PreAuthorize("hasRole('ADMIN')")
    @PostMapping("/api/admin/assistant/documents/{id}/reindex")
    public IndexStatus reindex(@PathVariable long id){
        var index=indexes.enqueue(id,true);
        return new IndexStatus(index.status(),index.errorCode(),index.chunkCount(),index.partialContent(),AssistantIndexService.retrievalMode(index));
    }
    @PreAuthorize("hasRole('ADMIN')")
    @PostMapping("/api/admin/assistant/reindex/all")
    public ReindexBatchResult reindexAll(){
        return indexes.reindexAll();
    }
    @PreAuthorize("hasRole('ADMIN')")
    @PostMapping("/api/admin/assistant/reindex/stale")
    public ReindexBatchResult reindexStaleOrFailed(){
        return indexes.reindexStaleOrFailed();
    }

    @PreAuthorize("hasRole('ADMIN')")
    @PostMapping("/api/admin/assistant/inventory/query")
    public com.hieu.edurepo.assistant.dto.AdminInventoryDtos.InventoryQueryResponse queryAdminInventory(
            @AuthenticationPrincipal CustomUserPrincipal p,
            @RequestBody(required = false) com.hieu.edurepo.assistant.dto.AdminInventoryDtos.InventoryApiRequest request) {
        long ownerId = owner(p);
        var response = adminInventoryService.queryForAdmin(ownerId, request);
        if (request != null && request.sessionId() != null && !request.sessionId().isBlank() && response.page() > 0) {
            try {
                conversations.appendGlobalAssistantPage(ownerId, request.sessionId(), response.answer());
                response = response.withSessionId(request.sessionId());
            } catch (RuntimeException ignored) {
            }
        }
        return response;
    }

    @PreAuthorize("hasRole('ADMIN')")
    @PostMapping("/api/assistant/inventory/my-documents")
    public com.hieu.edurepo.assistant.dto.AdminInventoryDtos.InventoryQueryResponse queryMyDocumentsInventory(
            @AuthenticationPrincipal CustomUserPrincipal p,
            @RequestBody(required = false) com.hieu.edurepo.assistant.dto.AdminInventoryDtos.InventoryApiRequest request) {
        long ownerId = owner(p);
        var response = adminInventoryService.queryMyDocuments(ownerId, request);
        if (request != null && request.sessionId() != null && !request.sessionId().isBlank() && response.page() > 0) {
            try {
                conversations.appendGlobalAssistantPage(ownerId, request.sessionId(), response.answer());
                response = response.withSessionId(request.sessionId());
            } catch (RuntimeException ignored) {
            }
        }
        return response;
    }
}
