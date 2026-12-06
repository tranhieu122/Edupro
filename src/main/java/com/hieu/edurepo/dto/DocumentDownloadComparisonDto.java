package com.hieu.edurepo.dto;

import java.util.List;

public record DocumentDownloadComparisonDto(
        String period,
        String previousLabel,
        String currentLabel,
        String timezone,
        List<Item> items
) {
    public record Item(
            int rank,
            Long documentId,
            String title,
            String detailUrl,
            long previousCount,
            long currentCount
    ) {
    }
}
