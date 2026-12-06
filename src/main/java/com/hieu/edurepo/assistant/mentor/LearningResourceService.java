package com.hieu.edurepo.assistant.mentor;

import com.hieu.edurepo.assistant.dto.AssistantData;
import com.hieu.edurepo.assistant.mentor.MentorDtos.ResourceRef;
import com.hieu.edurepo.assistant.mentor.MentorDtos.StructuredBlock;
import com.hieu.edurepo.assistant.retrieval.AssistantStore;
import com.hieu.edurepo.assistant.retrieval.DocumentRetrievalService;
import com.hieu.edurepo.assistant.security.AssistantAccessPolicy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.*;

/**
 * Tích hợp trực tiếp Hybrid Search (70% semantic / 30% keyword) hiện có của EduRepo
 * để đề xuất học liệu thật (có documentId, trang, mục, link xem & highlight).
 * Không bao giờ bịa tên tài liệu, số trang hoặc đường dẫn không tồn tại.
 */
@Service
public class LearningResourceService {

    private static final Logger log = LoggerFactory.getLogger(LearningResourceService.class);

    private final DocumentRetrievalService retrievalService;
    private final AssistantStore store;
    private final AssistantAccessPolicy accessPolicy;

    @Autowired
    public LearningResourceService(
            @Autowired(required = false) DocumentRetrievalService retrievalService,
            @Autowired(required = false) AssistantStore store,
            @Autowired(required = false) AssistantAccessPolicy accessPolicy
    ) {
        this.retrievalService = retrievalService;
        this.store = store;
        this.accessPolicy = accessPolicy;
    }

    public List<ResourceRef> findGroundedResources(String topicQuery, int maxItems) {
        if (retrievalService == null || store == null || accessPolicy == null
                || topicQuery == null || topicQuery.isBlank()) {
            return List.of();
        }
        try {
            DocumentRetrievalService.Context ctx = retrievalService.retrieveAny(topicQuery.trim(), "");
            if (ctx == null || ctx.chunks() == null || ctx.chunks().isEmpty()) {
                return List.of();
            }
            List<ResourceRef> out = new ArrayList<>();
            Set<String> seenDocPage = new HashSet<>();
            for (AssistantData.Chunk chunk : ctx.chunks()) {
                if (out.size() >= Math.max(1, maxItems)) break;
                try {
                    AssistantData.Index index = store.index(chunk.indexId());
                    accessPolicy.requireCurrent(index);
                    AssistantData.DocumentInfo doc = accessPolicy.document(index.documentId());
                    Integer page = chunk.pageNumber();
                    String key = doc.id() + ":" + Objects.toString(page, "0");
                    if (!seenDocPage.add(key)) continue;

                    String url = "/view/" + doc.id() + (page != null && page > 0 ? "#page=" + page : "");
                    String snippet = chunk.content() == null ? "" : chunk.content().replaceAll("\\s+", " ").trim();
                    if (snippet.length() > 180) snippet = snippet.substring(0, 180) + "...";

                    out.add(new ResourceRef(doc.id(), doc.title(), page, chunk.section(), url, snippet));
                } catch (Exception ignored) {
                    // Tài liệu không công khai hoặc chỉ mục cũ -> bỏ qua theo chính sách quyền truy cập
                }
            }
            return List.copyOf(out);
        } catch (Exception ex) {
            log.debug("Grounded resource retrieval skipped: {}", ex.getClass().getSimpleName());
            return List.of();
        }
    }

    public StructuredBlock buildResourceBlock(String topic, List<ResourceRef> resources) {
        if (resources == null || resources.isEmpty()) {
            return new StructuredBlock("resource_list", "Học liệu tham khảo trong EduRepo", Map.of(
                    "topic", Objects.toString(topic, ""),
                    "resources", List.of(),
                    "emptyMessage", "Hiện chưa tìm thấy tài liệu phù hợp trong kho học liệu EduRepo cho chủ đề \""
                            + Objects.toString(topic, "") + "\". Bạn có thể tiếp tục học trực tiếp cùng Gia sư AI hoặc tải thêm tài liệu lên hệ thống."
            ));
        }
        return new StructuredBlock("resource_list", "Học liệu EduRepo đề xuất (Hybrid Search 70/30)", Map.of(
                "topic", Objects.toString(topic, ""),
                "resources", resources,
                "emptyMessage", ""
        ));
    }
}
