-- После schema.sql в пустой тестовой базе. Любая неожиданная ошибка прерывает проверку.
BEGIN;

DO $checks$
DECLARE
    purchase bigint;
    other_purchase bigint;
    snap_a bigint;
    snap_b bigint;
    event_id bigint;
    file_a bytea := sha256('file-a'::bytea);
    file_b bytea := sha256('file-b'::bytea);
BEGIN
    INSERT INTO tenders (primary_platform, purchase_number) VALUES ('eis', '007') RETURNING id INTO purchase;
    INSERT INTO tenders (primary_platform, purchase_number) VALUES ('shop', '007') RETURNING id INTO other_purchase;
    BEGIN
        INSERT INTO tenders (primary_platform, purchase_number) VALUES ('eis', '007');
        RAISE EXCEPTION 'Допущен дубль закупки на одной площадке';
    EXCEPTION WHEN unique_violation THEN NULL;
    END;
    INSERT INTO lots (tender_id, lot_number) VALUES (purchase, '01'), (other_purchase, '02');
    BEGIN
        INSERT INTO lots (tender_id, lot_number) VALUES (purchase, '01');
        RAISE EXCEPTION 'Допущен дубль лота';
    EXCEPTION WHEN unique_violation THEN NULL;
    END;

    INSERT INTO notice_snapshots
        (tender_id, source, content_hash, kind, status, lots_known, documents_known, is_current)
    VALUES (purchase, 'source-a', sha256('a'::bytea), 'FZ_223', 'OPEN', true, true, true)
    RETURNING id INTO snap_a;
    INSERT INTO notice_snapshots
        (tender_id, source, content_hash, kind, status, lots_known, documents_known)
    VALUES (purchase, 'source-b', sha256('b'::bytea), 'FZ_223', 'OPEN', true, true)
    RETURNING id INTO snap_b;
    BEGIN
        UPDATE notice_snapshots SET tender_id = NULL WHERE id = snap_a;
        RAISE EXCEPTION 'Текущий снимок без закупки';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE notice_snapshots SET deadline_time = time '10:00' WHERE id = snap_a;
        RAISE EXCEPTION 'Время подачи заявки без даты';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        INSERT INTO notice_snapshots
            (tender_id, source, content_hash, kind, status, lots_known, documents_known)
        VALUES (purchase, 'source-b', sha256('b'::bytea), 'FZ_223', 'OPEN', true, true);
        RAISE EXCEPTION 'Повторный импорт создал второй снимок';
    EXCEPTION WHEN unique_violation THEN NULL;
    END;
    BEGIN
        UPDATE notice_snapshots SET is_current = true WHERE id = snap_b;
        RAISE EXCEPTION 'У закупки два текущих снимка';
    EXCEPTION WHEN unique_violation THEN NULL;
    END;
    INSERT INTO lot_rows (snapshot_id, row_no, price, currency)
    VALUES (snap_a, 1, 100000, 'RUB'), (snap_a, 2, 500000, 'RUB');
    INSERT INTO lot_rows (snapshot_id, row_no, tender_id, lot_number, reported_lot_number, price, currency)
    VALUES (snap_b, 1, purchase, '01', '01', 200000, 'RUB');
    BEGIN
        INSERT INTO lot_rows (snapshot_id, row_no, tender_id, lot_number)
        VALUES (snap_b, 2, purchase, '01');
        RAISE EXCEPTION 'Два раза указан один подтверждённый лот в снимке';
    EXCEPTION WHEN unique_violation THEN NULL;
    END;
    BEGIN
        INSERT INTO lot_rows (snapshot_id, row_no, tender_id, lot_number)
        VALUES (snap_b, 2, other_purchase, '02');
        RAISE EXCEPTION 'Снимок сослался на лот другой закупки';
    EXCEPTION WHEN foreign_key_violation THEN NULL;
    END;
    BEGIN
        UPDATE lot_rows SET tender_id = purchase WHERE snapshot_id = snap_a AND row_no = 1;
        RAISE EXCEPTION 'Допущена неполная ссылка на лот';
    EXCEPTION WHEN foreign_key_violation THEN NULL;
    END;
    RAISE NOTICE 'OK — ключи закупки и лота, два источника, повтор импорта и лоты без номера';

    INSERT INTO attachments (snapshot_id, file_no, name) VALUES (snap_a, 1, 'ТЗ'), (snap_b, 1, 'ТЗ');
    INSERT INTO document_versions (snapshot_id, file_no, sha256) VALUES (snap_a, 1, file_a), (snap_b, 1, file_b);
    INSERT INTO assessments (snapshot_id, assessment_no, rules_version, verdict)
    VALUES (snap_a, 1, 'v1', 'REVIEW'), (snap_b, 1, 'v1', 'REVIEW');
    INSERT INTO findings (snapshot_id, assessment_no, finding_no, row_no, criterion, verdict, reason,
                          file_no, sha256, excerpt)
    VALUES (snap_a, 1, 1, 1, 'TEAM', 'PASS', 'Можно работать одному', 1, file_a, 'От одного исполнителя'),
           (snap_a, 1, 2, 1, 'SUPPORT', 'REVIEW', 'График неизвестен', NULL, NULL, NULL);
    BEGIN
        UPDATE findings SET sha256 = file_b WHERE snapshot_id = snap_a AND finding_no = 1;
        RAISE EXCEPTION 'Вывод ссылается на документ чужого снимка';
    EXCEPTION WHEN foreign_key_violation THEN NULL;
    END;
    BEGIN
        UPDATE findings SET verdict = 'PASS' WHERE snapshot_id = snap_a AND finding_no = 2;
        RAISE EXCEPTION 'Положительный вывод без документа и цитаты';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    RAISE NOTICE 'OK — цитата из своего снимка, REVIEW без документа';

    INSERT INTO notifications
        (tender_id, snapshot_id, assessment_no, chat_id, change_no, reason, material_state, message_text)
    VALUES (purchase, snap_a, 1, 42, 1, 'NEW', '{"price":100000}', 'Цена 100 000 ₽')
    RETURNING id INTO event_id;
    BEGIN
        INSERT INTO notifications
            (tender_id, snapshot_id, assessment_no, chat_id, change_no, reason, material_state, message_text)
        VALUES (purchase, snap_b, 1, 42, 1, 'NEW', '{"price":100000}', 'Дубль от второго источника');
        RAISE EXCEPTION 'Два уведомления об одном изменении в одном чате';
    EXCEPTION WHEN unique_violation THEN NULL;
    END;
    BEGIN
        UPDATE notifications SET tender_id = other_purchase WHERE id = event_id;
        RAISE EXCEPTION 'Уведомление ссылается на снимок другой закупки';
    EXCEPTION WHEN foreign_key_violation THEN NULL;
    END;
    BEGIN
        UPDATE notifications SET status = 'SENDING', next_attempt_at = NULL WHERE id = event_id;
        RAISE EXCEPTION 'Отправка началась без срока блокировки';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    FOR n IN 1..2 LOOP
        UPDATE notifications SET status = 'SENDING', lease_until = now() + interval '1 minute',
                                 next_attempt_at = NULL WHERE id = event_id;
        INSERT INTO notification_attempts (notification_id, attempt_no) VALUES (event_id, n);
        IF n = 1 THEN
            UPDATE notification_attempts SET outcome = 'RETRY', error_code = '429', finished_at = now()
            WHERE notification_id = event_id AND attempt_no = n;
            UPDATE notifications SET status = 'PENDING', lease_until = NULL, next_attempt_at = now()
            WHERE id = event_id;
        ELSE
            UPDATE notification_attempts SET outcome = 'SENT', telegram_message_id = 7, finished_at = now()
            WHERE notification_id = event_id AND attempt_no = n;
            UPDATE notifications SET status = 'SENT', lease_until = NULL WHERE id = event_id;
        END IF;
    END LOOP;
    BEGIN
        INSERT INTO notification_attempts (notification_id, attempt_no) VALUES (event_id, 3);
        RAISE EXCEPTION 'Повторная отправка после успеха';
    EXCEPTION WHEN unique_violation THEN NULL;
    END;
    INSERT INTO notifications
        (tender_id, snapshot_id, assessment_no, chat_id, change_no, reason, material_state, message_text)
    VALUES (purchase, snap_b, 1, 42, 2, 'PRICE', '{"price":200000}', 'Цена 200 000 ₽'),
           (purchase, snap_a, 1, 42, 3, 'PRICE', '{"price":100000}', 'Цена вернулась к 100 000 ₽');
    RAISE NOTICE 'OK — три события A → B → A и две попытки доставки первого события';

    -- Сбой после сетевого запроса. Подтверждения доставки нет.
    UPDATE notifications SET status = 'SENDING', lease_until = now() + interval '1 minute',
                             next_attempt_at = NULL WHERE change_no = 2 RETURNING id INTO event_id;
    INSERT INTO notification_attempts (notification_id, attempt_no) VALUES (event_id, 1);
    BEGIN
        UPDATE notifications SET status = 'SENDING', lease_until = now() + interval '1 minute',
                                 next_attempt_at = NULL WHERE change_no = 3;
        RAISE EXCEPTION 'Одновременно отправляются два события одной закупки в один чат';
    EXCEPTION WHEN unique_violation THEN NULL;
    END;
    UPDATE notification_attempts SET outcome = 'UNKNOWN', error_code = 'TIMEOUT', finished_at = now()
    WHERE notification_id = event_id AND attempt_no = 1;
    UPDATE notifications SET status = 'UNKNOWN', lease_until = NULL WHERE id = event_id;
    BEGIN
        INSERT INTO notification_attempts (notification_id, attempt_no) VALUES (event_id, 2);
        RAISE EXCEPTION 'Повтор после неопределённого результата';
    EXCEPTION WHEN unique_violation THEN NULL;
    END;
    RAISE NOTICE 'OK — запрет параллельной отправки и повтора при UNKNOWN';
END;
$checks$;

SELECT n.change_no, n.material_state, n.status, a.attempt_no, a.outcome
FROM notifications n LEFT JOIN notification_attempts a ON a.notification_id = n.id
ORDER BY n.change_no, a.attempt_no;

SELECT count(*) FILTER (WHERE contype = 'p') AS primary_keys,
       count(*) FILTER (WHERE contype = 'f') AS foreign_keys,
       count(*) FILTER (WHERE contype = 'u') AS unique_constraints,
       count(*) FILTER (WHERE contype = 'c') AS check_constraints
FROM pg_constraint WHERE connamespace = 'public'::regnamespace;

ROLLBACK;
