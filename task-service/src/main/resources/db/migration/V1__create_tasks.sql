-- ${jsonType}: JSON on H2, JSONB on PostgreSQL (what Hibernate maps SqlTypes.JSON to); see application.yaml / application-docker.yaml
CREATE TABLE tasks (
    id                  UUID PRIMARY KEY,
    user_id             VARCHAR(255),
    status              VARCHAR(255),
    scale_factor        INTEGER,
    original_file_key   VARCHAR(255),
    result_file_key     VARCHAR(255),
    error_message       VARCHAR(255),
    routed_pool         VARCHAR(255),
    model_id            VARCHAR(255),
    routing_strategy    VARCHAR(255),
    routing_reason      VARCHAR(1000),
    estimated_cost_ms   BIGINT,
    features            ${jsonType},
    processed_model_id  VARCHAR(255),
    processing_ms       BIGINT,
    result_size_bytes   BIGINT,
    requested_profile   VARCHAR(255),
    quality             ${jsonType},
    created_at          TIMESTAMP(6) WITH TIME ZONE,
    updated_at          TIMESTAMP(6) WITH TIME ZONE
);
