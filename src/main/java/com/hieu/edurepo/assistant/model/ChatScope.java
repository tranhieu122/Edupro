package com.hieu.edurepo.assistant.model;

/**
 * Trusted assistant boundary. The controller/service path establishes this
 * value before intent classification; the LLM and query keywords never do.
 */
public enum ChatScope {
    GLOBAL,
    DOCUMENT,
    PRIVATE_FILE
}
