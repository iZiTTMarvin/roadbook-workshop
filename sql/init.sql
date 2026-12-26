CREATE DATABASE IF NOT EXISTS trip_assistant DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
USE trip_assistant;

CREATE TABLE IF NOT EXISTS sys_user (
    id            BIGINT PRIMARY KEY AUTO_INCREMENT,
    username      VARCHAR(64)  NOT NULL UNIQUE,
    password      VARCHAR(128) NOT NULL,
    nickname      VARCHAR(64)  DEFAULT NULL,
    role          VARCHAR(16)  NOT NULL DEFAULT 'USER',
    status        TINYINT      NOT NULL DEFAULT 1,
    preference_json JSON       DEFAULT NULL,
    created_at    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS trip_task_session (
    id              BIGINT PRIMARY KEY AUTO_INCREMENT,
    task_id         VARCHAR(64)  NOT NULL UNIQUE,
    user_id         BIGINT       NOT NULL,
    destination     VARCHAR(64)  DEFAULT NULL,
    start_date      DATE         DEFAULT NULL,
    end_date        DATE         DEFAULT NULL,
    days            INT          DEFAULT NULL,
    transport       VARCHAR(32)  DEFAULT NULL,
    lodging         VARCHAR(32)  DEFAULT NULL,
    budget_limit    DECIMAL(10,2) DEFAULT NULL,
    preference_snapshot JSON     DEFAULT NULL,
    raw_input       TEXT,
    plan_mode       VARCHAR(16)  NOT NULL DEFAULT 'MULTI',
    status          VARCHAR(24)  NOT NULL DEFAULT 'CREATED',
    latest_version  INT          NOT NULL DEFAULT 0,
    clarify_json    JSON         DEFAULT NULL,
    created_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    INDEX idx_trip_user (user_id),
    INDEX idx_trip_status (status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS trip_plan_version (
    id              BIGINT PRIMARY KEY AUTO_INCREMENT,
    task_id         VARCHAR(64)  NOT NULL,
    version_no      INT          NOT NULL,
    itinerary_json  JSON         NOT NULL,
    budget_json     JSON         DEFAULT NULL,
    packing_json    JSON         DEFAULT NULL,
    critique_json   JSON         DEFAULT NULL,
    revision_notes  JSON         DEFAULT NULL,
    summary         VARCHAR(512) DEFAULT NULL,
    created_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_task_version (task_id, version_no),
    INDEX idx_plan_task (task_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS trip_day_item (
    id            BIGINT PRIMARY KEY AUTO_INCREMENT,
    task_id       VARCHAR(64)  NOT NULL,
    version_no    INT          NOT NULL,
    day_index     INT          NOT NULL,
    seq           INT          NOT NULL,
    item_type     VARCHAR(24)  NOT NULL,
    name          VARCHAR(128) NOT NULL,
    poi_id        VARCHAR(64)  DEFAULT NULL,
    lng           DECIMAL(10,6) DEFAULT NULL,
    lat           DECIMAL(10,6) DEFAULT NULL,
    time_slot     VARCHAR(24)  DEFAULT NULL,
    duration_min  INT          DEFAULT NULL,
    cost          DECIMAL(10,2) DEFAULT NULL,
    notes         VARCHAR(512) DEFAULT NULL,
    polyline      TEXT,
    INDEX idx_item_task_ver (task_id, version_no),
    INDEX idx_item_day (task_id, version_no, day_index)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS poi_guide_favorite (
    id            BIGINT PRIMARY KEY AUTO_INCREMENT,
    kind          VARCHAR(16)  NOT NULL,
    user_id       BIGINT       DEFAULT NULL,
    city          VARCHAR(64)  NOT NULL,
    title         VARCHAR(128) NOT NULL,
    poi_id        VARCHAR(64)  DEFAULT NULL,
    lng           DECIMAL(10,6) DEFAULT NULL,
    lat           DECIMAL(10,6) DEFAULT NULL,
    content       TEXT,
    tags          VARCHAR(256) DEFAULT NULL,
    indoor        TINYINT      NOT NULL DEFAULT 0,
    created_at    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_fav_user (user_id),
    INDEX idx_guide_city (city, kind)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS ai_agent_trace (
    id              BIGINT PRIMARY KEY AUTO_INCREMENT,
    task_id         VARCHAR(64)  NOT NULL,
    agent_name      VARCHAR(64)  NOT NULL,
    prompt_summary  VARCHAR(512) DEFAULT NULL,
    tool_name       VARCHAR(64)  DEFAULT NULL,
    tool_params     TEXT,
    latency_ms      INT          DEFAULT NULL,
    token_usage     INT          DEFAULT NULL,
    status          VARCHAR(24)  NOT NULL,
    message         VARCHAR(512) DEFAULT NULL,
    created_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_trace_task (task_id),
    INDEX idx_trace_agent (agent_name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS trip_chat_turn (
    id              BIGINT PRIMARY KEY AUTO_INCREMENT,
    task_id         VARCHAR(64)  NOT NULL,
    run_id          VARCHAR(32)  NOT NULL,
    turn_no         INT          NOT NULL,
    kind            VARCHAR(16)  NOT NULL DEFAULT 'patch',
    user_input      TEXT         NOT NULL,
    status          VARCHAR(24)  NOT NULL DEFAULT 'RUNNING',
    version_no      INT          DEFAULT NULL,
    events_json     MEDIUMTEXT,
    clarify_json    JSON         DEFAULT NULL,
    started_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    finished_at     DATETIME     DEFAULT NULL,
    duration_ms     BIGINT       DEFAULT NULL,
    UNIQUE KEY uk_task_run (task_id, run_id),
    INDEX idx_turn_task (task_id, turn_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
