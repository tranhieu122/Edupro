package com.hieu.edurepo.service.impl;

import com.hieu.edurepo.dto.DocumentRatingSummary;
import com.hieu.edurepo.dto.FeaturedSlideDto;
import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.repository.DocumentRepository;
import com.hieu.edurepo.repository.DocumentReviewRepository;
import com.hieu.edurepo.service.FeaturedContentService;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
@Transactional(readOnly = true)
public class FeaturedContentServiceImpl implements FeaturedContentService {
    private final DocumentRepository documentRepository;
    private final DocumentReviewRepository documentReviewRepository;

    public FeaturedContentServiceImpl(DocumentRepository documentRepository,
                                      DocumentReviewRepository documentReviewRepository) {
        this.documentRepository = documentRepository;
        this.documentReviewRepository = documentReviewRepository;
    }

    @Override
    public List<FeaturedSlideDto> getFeaturedSlides() {
        List<Document> documents = documentRepository.findTopPublishedByViews(PageRequest.of(0, 5));
        Map<Long, DocumentRatingSummary> ratings = new HashMap<>();
        if (!documents.isEmpty()) {
            List<Long> ids = documents.stream().map(Document::getId).toList();
            for (DocumentRatingSummary summary : documentReviewRepository.findVisibleRatingSummaries(ids)) {
                ratings.put(summary.documentId(), summary);
            }
        }

        List<FeaturedSlideDto> slides = new ArrayList<>();
        for (Document document : documents) {
            DocumentRatingSummary summary = ratings.get(document.getId());
            Double average = summary != null && summary.reviewCount() > 0 && summary.averageRating() > 0
                    ? Math.round(summary.averageRating() * 10.0) / 10.0 : null;
            String author = document.getAuthorName();
            if (author == null || author.isBlank()) {
                author = document.getCreatedBy() != null && document.getCreatedBy().getFullName() != null
                        && !document.getCreatedBy().getFullName().isBlank()
                        ? document.getCreatedBy().getFullName()
                        : document.getDepartment() != null && document.getDepartment().getName() != null
                        ? document.getDepartment().getName() : "EduRepo";
            }

            FeaturedSlideDto slide = new FeaturedSlideDto();
            slide.setId(document.getId());
            slide.setType(FeaturedSlideDto.SlideType.DOCUMENT);
            slide.setBadgeText(document.getLearningResourceType() != null
                    ? document.getLearningResourceType().getLabel() : "Tài liệu số");
            slide.setTitle(document.getTitle());
            slide.setDescription(document.getDescription() != null && !document.getDescription().isBlank()
                    ? document.getDescription() : document.getSummary() != null ? document.getSummary() : "");
            slide.setAuthorOrInstructor(author);
            slide.setCategoryName(document.getCategory() != null && document.getCategory().getName() != null
                    ? document.getCategory().getName()
                    : document.getDepartment() != null && document.getDepartment().getName() != null
                    ? document.getDepartment().getName() : "Tài liệu học thuật");
            slide.setViewCount(document.getViewCount());
            slide.setRatingAvg(average);
            slide.setRatingCount(summary != null ? summary.reviewCount() : 0L);
            slide.setTargetUrl("/repository/" + document.getId());
            slide.setImageUrl("/repository/" + document.getId() + "/cover");
            slide.setFeaturedTag("TÀI LIỆU NỔI BẬT");
            slides.add(slide);
        }
        return slides;
    }
}
