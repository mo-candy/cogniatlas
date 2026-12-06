-- CogniAtlas v2.0 Core Schema (Compatible with PostgreSQL 16 & H2 PostgreSQL Mode)

CREATE TABLE IF NOT EXISTS learning_plans (
    slug                VARCHAR(80) PRIMARY KEY,
    topic               VARCHAR(200) NOT NULL,
    description         TEXT NOT NULL,
    target_level        VARCHAR(32) NOT NULL,
    duration_weeks      INT NOT NULL,
    source_type         VARCHAR(32) NOT NULL DEFAULT 'seed', -- seed | ai_goal | ai_document | cloned
    is_public           BOOLEAN NOT NULL DEFAULT FALSE,
    clone_count         INT NOT NULL DEFAULT 0,
    plan_json           TEXT NOT NULL,
    schedule_json       TEXT,
    journal_json        TEXT,
    source_chunks_json  TEXT,
    created_at          TIMESTAMP NOT NULL,
    updated_at          TIMESTAMP NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_learning_plans_public ON learning_plans (is_public, updated_at DESC);

CREATE TABLE IF NOT EXISTS node_progress (
    plan_slug           VARCHAR(80) NOT NULL,
    node_id             VARCHAR(40) NOT NULL,
    state               VARCHAR(24) NOT NULL, -- locked | available | in_progress | passed | overlearned
    stability           DOUBLE PRECISION NOT NULL DEFAULT 0.0,
    difficulty          DOUBLE PRECISION NOT NULL DEFAULT 5.0,
    reps                INT NOT NULL DEFAULT 0,
    lapses              INT NOT NULL DEFAULT 0,
    correct_streak      INT NOT NULL DEFAULT 0,
    last_score          DOUBLE PRECISION,
    due_at              TIMESTAMP,
    last_reviewed_at    TIMESTAMP,
    history_json        TEXT NOT NULL DEFAULT '[]',
    updated_at          TIMESTAMP NOT NULL,
    PRIMARY KEY (plan_slug, node_id),
    CONSTRAINT fk_progress_plan FOREIGN KEY (plan_slug) REFERENCES learning_plans (slug) ON DELETE CASCADE
);

CREATE INDEX IF NOT EXISTS idx_node_progress_due ON node_progress (plan_slug, due_at);

CREATE TABLE IF NOT EXISTS blind_spots (
    id                  VARCHAR(64) PRIMARY KEY,
    plan_slug           VARCHAR(80) NOT NULL,
    node_id             VARCHAR(40) NOT NULL,
    concept             VARCHAR(200) NOT NULL,
    misconception       TEXT NOT NULL,
    remediation         TEXT NOT NULL,
    severity            VARCHAR(16) NOT NULL DEFAULT 'medium', -- low | medium | high
    resolved            BOOLEAN NOT NULL DEFAULT FALSE,
    created_at          TIMESTAMP NOT NULL,
    CONSTRAINT fk_blindspot_plan FOREIGN KEY (plan_slug) REFERENCES learning_plans (slug) ON DELETE CASCADE
);

CREATE INDEX IF NOT EXISTS idx_blind_spots_plan ON blind_spots (plan_slug, resolved, created_at DESC);

CREATE TABLE IF NOT EXISTS review_activity (
    id                  VARCHAR(64) PRIMARY KEY,
    plan_slug           VARCHAR(80) NOT NULL,
    node_id             VARCHAR(40) NOT NULL,
    mode                VARCHAR(24) NOT NULL, -- quiz_l1 | quiz_l2 | feynman_l3 | relearn
    passed              BOOLEAN NOT NULL,
    score               DOUBLE PRECISION NOT NULL,
    activity_date       VARCHAR(10) NOT NULL, -- YYYY-MM-DD for 30-day heatmap
    created_at          TIMESTAMP NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_review_activity_date ON review_activity (activity_date, plan_slug);

CREATE TABLE IF NOT EXISTS agent_runs (
    run_id              VARCHAR(64) PRIMARY KEY,
    idempotency_key     VARCHAR(128) UNIQUE,
    run_type            VARCHAR(32) NOT NULL, -- goal_plan | doc_to_dag
    status              VARCHAR(32) NOT NULL, -- QUEUED | CHUNKING | GENERATING_DAG | VALIDATING | REPAIRING | SCHEDULING | AWAITING_CONFIRM | CONFIRMED | FAILED
    input_json          TEXT NOT NULL,
    draft_json          TEXT,
    error_message       TEXT,
    repair_attempts     INT NOT NULL DEFAULT 0,
    used_fallback       BOOLEAN NOT NULL DEFAULT FALSE,
    total_prompt_tokens INT NOT NULL DEFAULT 0,
    total_comp_tokens   INT NOT NULL DEFAULT 0,
    total_latency_ms    BIGINT NOT NULL DEFAULT 0,
    confirmed_slug      VARCHAR(80),
    created_at          TIMESTAMP NOT NULL,
    updated_at          TIMESTAMP NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_agent_runs_created ON agent_runs (created_at DESC);

CREATE TABLE IF NOT EXISTS agent_steps (
    id                  VARCHAR(64) PRIMARY KEY,
    run_id              VARCHAR(64) NOT NULL,
    step_order          INT NOT NULL,
    stage               VARCHAR(32) NOT NULL,
    status              VARCHAR(24) NOT NULL, -- RUNNING | DONE | RETRIED | FALLBACK | FAILED
    summary             TEXT NOT NULL,
    details_json        TEXT,
    prompt_tokens       INT NOT NULL DEFAULT 0,
    comp_tokens         INT NOT NULL DEFAULT 0,
    latency_ms          BIGINT NOT NULL DEFAULT 0,
    created_at          TIMESTAMP NOT NULL,
    CONSTRAINT fk_steps_run FOREIGN KEY (run_id) REFERENCES agent_runs (run_id) ON DELETE CASCADE
);

CREATE INDEX IF NOT EXISTS idx_agent_steps_run ON agent_steps (run_id, step_order);

CREATE TABLE IF NOT EXISTS llm_audit_logs (
    id                  VARCHAR(64) PRIMARY KEY,
    run_id              VARCHAR(64),
    operation           VARCHAR(48) NOT NULL, -- plan_dag | plan_repair | plan_schedule | judge_l2 | feynman_l3 | test_conn
    provider_url        VARCHAR(255) NOT NULL,
    model               VARCHAR(100) NOT NULL,
    prompt_tokens       INT NOT NULL DEFAULT 0,
    completion_tokens   INT NOT NULL DEFAULT 0,
    latency_ms          BIGINT NOT NULL DEFAULT 0,
    success             BOOLEAN NOT NULL,
    fallback_triggered  BOOLEAN NOT NULL DEFAULT FALSE,
    error_code          VARCHAR(64),
    created_at          TIMESTAMP NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_llm_audit_created ON llm_audit_logs (created_at DESC);

CREATE TABLE IF NOT EXISTS feynman_sessions (
    session_id          VARCHAR(64) PRIMARY KEY,
    plan_slug           VARCHAR(80) NOT NULL,
    node_id             VARCHAR(40) NOT NULL,
    persona             VARCHAR(32) NOT NULL, -- interviewer | curious_novice
    status              VARCHAR(24) NOT NULL, -- ACTIVE | PASSED | FAILED
    turn_count          INT NOT NULL DEFAULT 0,
    max_turns           INT NOT NULL DEFAULT 4,
    turns_json          TEXT NOT NULL DEFAULT '[]',
    summary_memory      TEXT,
    final_rubric_json   TEXT,
    created_at          TIMESTAMP NOT NULL,
    updated_at          TIMESTAMP NOT NULL
);

CREATE TABLE IF NOT EXISTS app_settings (
    setting_key         VARCHAR(64) PRIMARY KEY,
    setting_value       TEXT NOT NULL,
    encrypted           BOOLEAN NOT NULL DEFAULT FALSE,
    updated_at          TIMESTAMP NOT NULL
);

CREATE TABLE IF NOT EXISTS eval_reports (
    report_id           VARCHAR(64) PRIMARY KEY,
    model               VARCHAR(100) NOT NULL,
    mode                VARCHAR(24) NOT NULL, -- live | deterministic_sim
    case_count          INT NOT NULL,
    first_pass_rate     DOUBLE PRECISION NOT NULL,
    final_success_rate  DOUBLE PRECISION NOT NULL,
    acyclic_rate        DOUBLE PRECISION NOT NULL,
    citation_hit_rate   DOUBLE PRECISION NOT NULL,
    p50_latency_ms      BIGINT NOT NULL,
    p95_latency_ms      BIGINT NOT NULL,
    avg_total_tokens    INT NOT NULL,
    report_json         TEXT NOT NULL,
    created_at          TIMESTAMP NOT NULL
);
