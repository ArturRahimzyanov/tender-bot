-- Выполняйте запросы по одному в консоли PostgreSQL для базы tenderbot.
-- Все примеры читают текущие снимки СпросРадара. Фильтр is_current исключает историю.

-- 1. Одна строка на закупку. Номер берём из tenders, цену и срок из снимка.
SELECT t.id AS tender_id, t.primary_platform, t.purchase_number,
       s.id AS snapshot_id, s.price, s.currency,
       s.deadline_date, s.deadline_time, s.deadline_zone
FROM tenders t
INNER JOIN notice_snapshots s ON s.tender_id = t.id
WHERE s.is_current AND s.source = 'sprosradar'
ORDER BY t.id;

-- 2. Одна строка на позицию извещения. row_no — позиция внутри снимка.
-- Замените LEFT JOIN на INNER JOIN, чтобы оставить только подтверждённые лоты.
SELECT t.purchase_number, r.row_no, r.price AS lot_price, r.currency,
       r.source_lot_id, l.lot_number AS confirmed_number
FROM tenders t
JOIN notice_snapshots s ON s.tender_id = t.id
JOIN lot_rows r ON r.snapshot_id = s.id
LEFT JOIN lots l ON l.tender_id = r.tender_id AND l.lot_number = r.lot_number
WHERE s.is_current AND s.source = 'sprosradar'
ORDER BY t.id, r.row_no;

-- 3. Сохраняем закупку даже без вложений и вложение даже без полученного файла.
-- COUNT(v.sha256) считает только найденные версии. COUNT(*) включает и строку с NULL.
SELECT t.purchase_number, s.documents_known, s.package_complete,
       a.file_no, a.name, count(v.sha256) AS file_versions
FROM tenders t
JOIN notice_snapshots s ON s.tender_id = t.id
LEFT JOIN attachments a ON a.snapshot_id = s.id
LEFT JOIN document_versions v ON v.snapshot_id = a.snapshot_id AND v.file_no = a.file_no
WHERE s.is_current AND s.source = 'sprosradar'
GROUP BY t.id, s.id, a.snapshot_id, a.file_no
ORDER BY t.id, a.file_no;

-- 4. Диагностика повторов. При прямом JOIN каждая позиция соединяется с каждым
-- вложением снимка. Цена извещения тоже повторяется в каждой полученной строке.
SELECT t.purchase_number, count(DISTINCT r.row_no) AS positions,
       count(DISTINCT a.file_no) AS attachments, count(*) AS joined_rows
FROM tenders t
JOIN notice_snapshots s ON s.tender_id = t.id
LEFT JOIN lot_rows r ON r.snapshot_id = s.id
LEFT JOIN attachments a ON a.snapshot_id = s.id
WHERE s.is_current AND s.source = 'sprosradar'
GROUP BY t.id, s.id
ORDER BY joined_rows DESC, t.id;

-- 5. Одна строка на снимок. Сначала считаем позиции и документы независимо.
-- NULL означает неизвестный состав, 0 — известный пустой список.
WITH positions AS (
    SELECT snapshot_id, count(*) AS n FROM lot_rows GROUP BY snapshot_id
), documents AS (
    SELECT snapshot_id, count(*) AS n FROM attachments GROUP BY snapshot_id
)
SELECT t.purchase_number, s.price, s.currency,
       CASE WHEN s.lots_known THEN coalesce(p.n, 0) END AS positions,
       CASE WHEN s.documents_known THEN coalesce(d.n, 0) END AS attachments,
       s.first_seen_at, s.last_seen_at, encode(s.content_hash, 'hex') AS content_hash
FROM tenders t
JOIN notice_snapshots s ON s.tender_id = t.id
LEFT JOIN positions p ON p.snapshot_id = s.id
LEFT JOIN documents d ON d.snapshot_id = s.id
WHERE s.is_current AND s.source = 'sprosradar'
ORDER BY t.id;
