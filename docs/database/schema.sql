-- Проект следующих миграций после V1. Проверка вместе с V1 через sh docs/database/check.sh.

-- Один запуск оценки всей карточки с выводами по отдельным строкам или общими условиями.
CREATE TABLE assessments (
    snapshot_id bigint NOT NULL REFERENCES notice_snapshots (id),
    assessment_no integer NOT NULL CHECK (assessment_no > 0),
    assessed_at timestamptz NOT NULL DEFAULT now(),
    rules_version text NOT NULL CHECK (rules_version ~ '[^[:space:]]'),
    verdict text NOT NULL CHECK (verdict IN ('MATCH', 'REJECT', 'REVIEW')),
    complexity text,
    risks text,
    PRIMARY KEY (snapshot_id, assessment_no)
);

CREATE TABLE findings (
    snapshot_id bigint NOT NULL,
    assessment_no integer NOT NULL,
    finding_no integer NOT NULL CHECK (finding_no > 0),
    row_no integer,
    criterion text NOT NULL CHECK (criterion ~ '[^[:space:]]'),
    verdict text NOT NULL CHECK (verdict IN ('PASS', 'FAIL', 'REVIEW')),
    reason text NOT NULL CHECK (reason ~ '[^[:space:]]'),
    file_no integer,
    sha256 bytea,
    excerpt text CHECK (excerpt ~ '[^[:space:]]'),
    PRIMARY KEY (snapshot_id, assessment_no, finding_no),
    FOREIGN KEY (snapshot_id, assessment_no) REFERENCES assessments (snapshot_id, assessment_no),
    FOREIGN KEY (snapshot_id, row_no) REFERENCES lot_rows (snapshot_id, row_no),
    FOREIGN KEY (snapshot_id, file_no, sha256) REFERENCES document_versions (snapshot_id, file_no, sha256),
    CHECK (num_nonnulls(file_no, sha256, excerpt) = 3 OR
           (verdict = 'REVIEW' AND num_nonnulls(file_no, sha256, excerpt) = 0))
);

-- Одно событие на чат и значимое изменение закупки. Текст фиксируется до отправки.
CREATE TABLE notifications (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tender_id bigint NOT NULL,
    snapshot_id bigint NOT NULL,
    assessment_no integer NOT NULL,
    chat_id bigint NOT NULL,
    change_no bigint NOT NULL CHECK (change_no > 0),
    reason text NOT NULL CHECK (reason ~ '[^[:space:]]'),
    material_state jsonb NOT NULL CHECK (jsonb_typeof(material_state) = 'object'),
    message_text text NOT NULL CHECK (message_text ~ '[^[:space:]]'),
    created_at timestamptz NOT NULL DEFAULT now(),
    status text NOT NULL DEFAULT 'PENDING'
        CHECK (status IN ('PENDING', 'SENDING', 'SENT', 'FAILED', 'UNKNOWN', 'SUPERSEDED')),
    next_attempt_at timestamptz DEFAULT now(),
    lease_until timestamptz,
    UNIQUE (tender_id, chat_id, change_no),
    FOREIGN KEY (snapshot_id, tender_id) REFERENCES notice_snapshots (id, tender_id),
    FOREIGN KEY (snapshot_id, assessment_no) REFERENCES assessments (snapshot_id, assessment_no),
    CHECK ((status = 'PENDING') = (next_attempt_at IS NOT NULL)),
    CHECK ((status = 'SENDING') = (lease_until IS NOT NULL))
);

CREATE INDEX notifications_ready ON notifications (next_attempt_at, id) WHERE status = 'PENDING';
CREATE INDEX notifications_lease ON notifications (lease_until) WHERE status = 'SENDING';
CREATE UNIQUE INDEX notifications_in_flight ON notifications (tender_id, chat_id) WHERE status = 'SENDING';
CREATE INDEX notifications_assessment ON notifications (snapshot_id, assessment_no);

CREATE TABLE notification_attempts (
    notification_id bigint NOT NULL REFERENCES notifications (id),
    attempt_no integer NOT NULL CHECK (attempt_no > 0),
    started_at timestamptz NOT NULL DEFAULT now(),
    finished_at timestamptz,
    outcome text NOT NULL DEFAULT 'STARTED'
        CHECK (outcome IN ('STARTED', 'SENT', 'RETRY', 'FAILED', 'UNKNOWN')),
    error_code text,
    telegram_message_id bigint,
    PRIMARY KEY (notification_id, attempt_no),
    CHECK (finished_at >= started_at),
    CHECK ((outcome = 'STARTED') = (finished_at IS NULL)),
    CHECK ((outcome = 'SENT') = (telegram_message_id IS NOT NULL)),
    CHECK ((outcome IN ('RETRY', 'FAILED', 'UNKNOWN')) = (error_code IS NOT NULL))
);

-- Требует разобрать неопределённый исход до новой попытки.
CREATE UNIQUE INDEX attempts_guard ON notification_attempts (notification_id)
    WHERE outcome IN ('STARTED', 'SENT', 'UNKNOWN');
