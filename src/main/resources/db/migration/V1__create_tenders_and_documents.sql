-- Закупки, снимки извещений, лоты и версии документов.

CREATE TABLE tenders (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    primary_platform text NOT NULL CHECK (primary_platform ~ '^[^[:space:]]+$'),
    purchase_number text NOT NULL CHECK (purchase_number !~ '^[[:space:]]|[[:space:]]$|^$'),
    UNIQUE (primary_platform, purchase_number)
);

CREATE TABLE lots (
    tender_id bigint NOT NULL REFERENCES tenders (id),
    lot_number text NOT NULL CHECK (lot_number !~ '^[[:space:]]|[[:space:]]$|^$'),
    PRIMARY KEY (tender_id, lot_number)
);

-- Один снимок на вариант данных источника. Неподтверждённая закупка остаётся без tender_id.
CREATE TABLE notice_snapshots (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tender_id bigint REFERENCES tenders (id),
    source text NOT NULL CHECK (source ~ '^[^[:space:]]+$'),
    reported_number text,
    source_version text,
    content_hash bytea NOT NULL CHECK (octet_length(content_hash) = 32),
    first_seen_at timestamptz NOT NULL DEFAULT now(),
    last_seen_at timestamptz NOT NULL DEFAULT now(),
    is_current boolean NOT NULL DEFAULT false,
    kind text NOT NULL CHECK (kind IN ('FZ_223', 'COMMERCIAL', 'UNKNOWN')),
    status text NOT NULL CHECK (status IN ('OPEN', 'CLOSED', 'CANCELLED', 'UNKNOWN')),
    title text,
    primary_url text,
    source_url text,
    price numeric CHECK (price >= 0 AND price < 'Infinity'::numeric),
    currency text CHECK (currency ~ '^[A-Z]{3}$'),
    deadline_date date,
    deadline_time time,
    deadline_zone text CHECK (deadline_zone ~ '[^[:space:]]'),
    lots_known boolean NOT NULL,
    documents_known boolean NOT NULL,
    package_complete boolean,
    CHECK (last_seen_at >= first_seen_at),
    CHECK (NOT is_current OR tender_id IS NOT NULL),
    CHECK (deadline_date IS NOT NULL OR (deadline_time IS NULL AND deadline_zone IS NULL)),
    UNIQUE (tender_id, source, content_hash),
    -- Составной FK из lot_rows проверяет принадлежность к закупке.
    UNIQUE (id, tender_id)
);

CREATE UNIQUE INDEX snapshots_current ON notice_snapshots (tender_id) WHERE is_current;
CREATE INDEX snapshots_history ON notice_snapshots (tender_id, first_seen_at DESC, id DESC);
CREATE INDEX snapshots_open ON notice_snapshots (deadline_date, id)
    WHERE is_current AND status = 'OPEN';

-- Позиция уникальна внутри одного ответа. У строки без номера нет ссылки на lots.
CREATE TABLE lot_rows (
    snapshot_id bigint NOT NULL REFERENCES notice_snapshots (id),
    row_no integer NOT NULL CHECK (row_no > 0),
    source_lot_id text,
    reported_lot_number text,
    tender_id bigint,
    lot_number text,
    title text,
    price numeric CHECK (price >= 0 AND price < 'Infinity'::numeric),
    currency text CHECK (currency ~ '^[A-Z]{3}$'),
    PRIMARY KEY (snapshot_id, row_no),
    UNIQUE (snapshot_id, lot_number),
    FOREIGN KEY (snapshot_id, tender_id) REFERENCES notice_snapshots (id, tender_id),
    FOREIGN KEY (tender_id, lot_number) REFERENCES lots (tender_id, lot_number) MATCH FULL
);

CREATE INDEX rows_by_lot ON lot_rows (tender_id, lot_number, snapshot_id) WHERE lot_number IS NOT NULL;

CREATE TABLE attachments (
    snapshot_id bigint NOT NULL REFERENCES notice_snapshots (id),
    file_no integer NOT NULL CHECK (file_no > 0),
    name text,
    url text,
    PRIMARY KEY (snapshot_id, file_no),
    CHECK (coalesce(name, '') ~ '[^[:space:]]' OR coalesce(url, '') ~ '[^[:space:]]')
);

-- Вложение может быть недоступно или со временем отдавать другие байты по той же ссылке.
CREATE TABLE document_versions (
    snapshot_id bigint NOT NULL,
    file_no integer NOT NULL,
    sha256 bytea NOT NULL CHECK (octet_length(sha256) = 32),
    fetched_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (snapshot_id, file_no, sha256),
    FOREIGN KEY (snapshot_id, file_no) REFERENCES attachments (snapshot_id, file_no)
);
