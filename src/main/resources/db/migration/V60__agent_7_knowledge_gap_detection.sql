-- EduRepo Agent 7.0 – Phase 05: Intelligent Knowledge Gap Detection Schema (§21)
-- Compatible with MySQL 8 and H2 test databases; strictly additive, never alters existing categories or documents.

CREATE TABLE IF NOT EXISTS agent_knowledge_topics (
    id                  BIGINT AUTO_INCREMENT PRIMARY KEY,
    topic_id            VARCHAR(64) NOT NULL UNIQUE,
    topic_key           VARCHAR(120) NOT NULL UNIQUE,
    topic_name          VARCHAR(200) NOT NULL,
    domain_name         VARCHAR(150) NOT NULL,
    parent_topic_id     VARCHAR(64),
    keywords_json       TEXT,
    question_count      INT NOT NULL DEFAULT 0,
    unique_user_count   INT NOT NULL DEFAULT 0,
    existing_doc_count  INT NOT NULL DEFAULT 0,
    coverage_score      DOUBLE NOT NULL DEFAULT 0.0,
    demand_score        DOUBLE NOT NULL DEFAULT 0.0,
    gap_score           DOUBLE NOT NULL DEFAULT 0.0,
    content_hash        VARCHAR(64),
    last_detected_at_utc VARCHAR(40),
    created_at_utc      VARCHAR(40) NOT NULL,
    updated_at_utc      VARCHAR(40) NOT NULL,
    version_number      BIGINT NOT NULL DEFAULT 1
);

CREATE INDEX idx_kg_topics_domain ON agent_knowledge_topics (domain_name);
CREATE INDEX idx_kg_topics_gap ON agent_knowledge_topics (gap_score);

CREATE TABLE IF NOT EXISTS agent_knowledge_gaps (
    id                  BIGINT AUTO_INCREMENT PRIMARY KEY,
    gap_id              VARCHAR(64) NOT NULL UNIQUE,
    topic_id            VARCHAR(64) NOT NULL,
    gap_type            VARCHAR(40) NOT NULL,
    status              VARCHAR(32) NOT NULL,
    severity            VARCHAR(20) NOT NULL,
    priority_tier       VARCHAR(20) NOT NULL,
    priority_score      DOUBLE NOT NULL DEFAULT 0.0,
    demand_score        DOUBLE NOT NULL DEFAULT 0.0,
    coverage_score      DOUBLE NOT NULL DEFAULT 0.0,
    confidence_score    DOUBLE NOT NULL DEFAULT 0.0,
    question_count      INT NOT NULL DEFAULT 0,
    unique_user_count   INT NOT NULL DEFAULT 0,
    related_doc_count   INT NOT NULL DEFAULT 0,
    evidence_reference  TEXT,
    root_cause_summary  VARCHAR(500),
    created_at_utc      VARCHAR(40) NOT NULL,
    updated_at_utc      VARCHAR(40) NOT NULL,
    last_detected_at_utc VARCHAR(40) NOT NULL,
    resolved_at_utc     VARCHAR(40),
    version_number      BIGINT NOT NULL DEFAULT 1,
    CONSTRAINT fk_kg_gap_topic FOREIGN KEY (topic_id) REFERENCES agent_knowledge_topics (topic_id)
);

CREATE INDEX idx_kg_gaps_status_prio ON agent_knowledge_gaps (status, priority_score);
CREATE INDEX idx_kg_gaps_type ON agent_knowledge_gaps (gap_type);
CREATE INDEX idx_kg_gaps_topic ON agent_knowledge_gaps (topic_id);

CREATE TABLE IF NOT EXISTS agent_knowledge_gap_events (
    id                  BIGINT AUTO_INCREMENT PRIMARY KEY,
    event_id            VARCHAR(64) NOT NULL UNIQUE,
    gap_id              VARCHAR(64) NOT NULL,
    from_status         VARCHAR(32),
    to_status           VARCHAR(32) NOT NULL,
    trigger_source      VARCHAR(64) NOT NULL,
    actor               VARCHAR(120),
    note                VARCHAR(500),
    occurred_at_utc     VARCHAR(40) NOT NULL,
    CONSTRAINT fk_kg_event_gap FOREIGN KEY (gap_id) REFERENCES agent_knowledge_gaps (gap_id)
);

CREATE INDEX idx_kg_events_gap ON agent_knowledge_gap_events (gap_id, occurred_at_utc);

CREATE TABLE IF NOT EXISTS agent_knowledge_coverage (
    id                  BIGINT AUTO_INCREMENT PRIMARY KEY,
    coverage_id         VARCHAR(64) NOT NULL UNIQUE,
    topic_id            VARCHAR(64) NOT NULL,
    domain_name         VARCHAR(150) NOT NULL,
    document_count      INT NOT NULL DEFAULT 0,
    coverage_score      DOUBLE NOT NULL DEFAULT 0.0,
    coverage_level      VARCHAR(32) NOT NULL,
    evidence_quality    DOUBLE NOT NULL DEFAULT 0.0,
    diversity_score     DOUBLE NOT NULL DEFAULT 0.0,
    rag_retrievability  DOUBLE NOT NULL DEFAULT 0.0,
    measured_at_utc     VARCHAR(40) NOT NULL,
    CONSTRAINT fk_kg_cov_topic FOREIGN KEY (topic_id) REFERENCES agent_knowledge_topics (topic_id)
);

CREATE INDEX idx_kg_cov_domain ON agent_knowledge_coverage (domain_name, measured_at_utc);

CREATE TABLE IF NOT EXISTS agent_knowledge_demands (
    id                  BIGINT AUTO_INCREMENT PRIMARY KEY,
    demand_id           VARCHAR(64) NOT NULL UNIQUE,
    topic_id            VARCHAR(64) NOT NULL,
    bucket_date         VARCHAR(16) NOT NULL,
    search_count        INT NOT NULL DEFAULT 0,
    rag_query_count     INT NOT NULL DEFAULT 0,
    unanswered_count    INT NOT NULL DEFAULT 0,
    unique_users        INT NOT NULL DEFAULT 0,
    view_download_weight DOUBLE NOT NULL DEFAULT 0.0,
    growth_rate_percent DOUBLE NOT NULL DEFAULT 0.0,
    spam_filtered_count INT NOT NULL DEFAULT 0,
    updated_at_utc      VARCHAR(40) NOT NULL,
    CONSTRAINT uk_kg_demand_topic_date UNIQUE (topic_id, bucket_date),
    CONSTRAINT fk_kg_demand_topic FOREIGN KEY (topic_id) REFERENCES agent_knowledge_topics (topic_id)
);

CREATE INDEX idx_kg_demands_date ON agent_knowledge_demands (bucket_date);

CREATE TABLE IF NOT EXISTS agent_knowledge_recommendations (
    id                  BIGINT AUTO_INCREMENT PRIMARY KEY,
    recommendation_id   VARCHAR(64) NOT NULL UNIQUE,
    gap_id              VARCHAR(64) NOT NULL,
    topic_id            VARCHAR(64) NOT NULL,
    action_type         VARCHAR(48) NOT NULL,
    target_skill_level  VARCHAR(24),
    target_language     VARCHAR(16),
    priority_tier       VARCHAR(20) NOT NULL,
    rationale           TEXT,
    missing_outline     TEXT,
    expected_impact     VARCHAR(300),
    verification_plan   VARCHAR(300),
    status              VARCHAR(32) NOT NULL DEFAULT 'RECOMMENDED',
    created_at_utc      VARCHAR(40) NOT NULL,
    updated_at_utc      VARCHAR(40) NOT NULL,
    CONSTRAINT fk_kg_rec_gap FOREIGN KEY (gap_id) REFERENCES agent_knowledge_gaps (gap_id)
);

CREATE INDEX idx_kg_rec_status ON agent_knowledge_recommendations (status, priority_tier);

CREATE TABLE IF NOT EXISTS agent_knowledge_relationships (
    id                  BIGINT AUTO_INCREMENT PRIMARY KEY,
    relationship_id     VARCHAR(64) NOT NULL UNIQUE,
    from_topic_id       VARCHAR(64) NOT NULL,
    to_topic_id         VARCHAR(64) NOT NULL,
    relation_type       VARCHAR(32) NOT NULL,
    verification_status VARCHAR(24) NOT NULL DEFAULT 'VERIFIED',
    source_origin       VARCHAR(32) NOT NULL DEFAULT 'RULE_BASED',
    created_at_utc      VARCHAR(40) NOT NULL,
    CONSTRAINT uk_kg_rel_edge UNIQUE (from_topic_id, to_topic_id, relation_type)
);

CREATE INDEX idx_kg_rel_from ON agent_knowledge_relationships (from_topic_id);
CREATE INDEX idx_kg_rel_to ON agent_knowledge_relationships (to_topic_id);

CREATE TABLE IF NOT EXISTS agent_knowledge_verifications (
    id                  BIGINT AUTO_INCREMENT PRIMARY KEY,
    verification_id     VARCHAR(64) NOT NULL UNIQUE,
    gap_id              VARCHAR(64) NOT NULL,
    topic_id            VARCHAR(64) NOT NULL,
    document_id         BIGINT,
    coverage_before     DOUBLE NOT NULL,
    coverage_after      DOUBLE NOT NULL,
    queries_tested      INT NOT NULL DEFAULT 0,
    queries_passed      INT NOT NULL DEFAULT 0,
    reflection_approved BOOLEAN NOT NULL DEFAULT FALSE,
    verdict             VARCHAR(32) NOT NULL,
    note                VARCHAR(500),
    verified_at_utc     VARCHAR(40) NOT NULL,
    CONSTRAINT fk_kg_ver_gap FOREIGN KEY (gap_id) REFERENCES agent_knowledge_gaps (gap_id)
);

CREATE INDEX idx_kg_ver_gap ON agent_knowledge_verifications (gap_id, verified_at_utc);

CREATE TABLE IF NOT EXISTS agent_knowledge_reports (
    id                  BIGINT AUTO_INCREMENT PRIMARY KEY,
    report_id           VARCHAR(64) NOT NULL UNIQUE,
    report_type         VARCHAR(40) NOT NULL,
    topics_analyzed     INT NOT NULL DEFAULT 0,
    gaps_detected       INT NOT NULL DEFAULT 0,
    overall_coverage    DOUBLE NOT NULL DEFAULT 0.0,
    verified_facts_json TEXT,
    ai_insights_json    TEXT,
    created_at_utc      VARCHAR(40) NOT NULL
);

CREATE INDEX idx_kg_reports_created ON agent_knowledge_reports (created_at_utc);
