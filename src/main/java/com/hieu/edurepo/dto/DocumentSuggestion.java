package com.hieu.edurepo.dto;

/** Only the fields returned by the public autocomplete endpoint. */
public record DocumentSuggestion(Long id, String title, String categoryName,
                                 String authorName, String fileType) {
}
