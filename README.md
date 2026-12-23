# TenderBot

TenderBot — Telegram-бот на Kotlin/JVM и Spring Boot для поиска коммерческих закупок и закупок по 223-ФЗ в сфере мобильной разработки. В приоритете Android, iOS, Kotlin Multiplatform и Telegram Mini Apps.

Проект в разработке. По умолчанию [локальный пример](src/main/kotlin/ru/tenderbot/app/ExportDemo.kt) выбирает открытую CSV-выгрузку без обращения к площадкам. Отдельной командой можно запросить закупки по 223-ФЗ у СпросРадара. Сбор по расписанию и отправка в Telegram пока не подключены.

## Запуск

Требуется [JDK 21](build.gradle.kts#L14). Запускайте команды из корня проекта.

```sh
./gradlew bootRun    # Запустить пример, также работает ./gradlew run
./gradlew test       # Запустить тесты без Docker
./gradlew jdbcTest --rerun  # Проверить репозиторий в одноразовой PostgreSQL и увидеть SQL
```

## Локальная PostgreSQL

База запускается отдельно от приложения. Локальный пример, поиск закупок без дополнительных профилей и `./gradlew test` работают без PostgreSQL. Профиль `postgres` применяет миграции Flyway и подключает репозиторий Spring Data JDBC. Для записи снимков СпросРадара укажите флаг `--save` вместе с `--sprosradar` и профилем `postgres`.

[ER-диаграмма](docs/database/tenderbot.svg) и [проект схемы](docs/database/README.md) описывают хранение лотов, документов и истории уведомлений. Проверка `sh docs/database/check.sh` использует отдельный одноразовый контейнер.

При первом запуске из корня проекта создайте локальный `.env` с двумя разными паролями. Если файл уже есть, сохраните его. Следующая команда не перезаписывает существующий файл.

```sh
(
  set -eC
  umask 077
  admin=$(openssl rand -hex 32)
  app=$(openssl rand -hex 32)
  printf 'TENDERBOT_POSTGRES_PASSWORD=%s\nTENDERBOT_DB_PASSWORD=%s\n' "$admin" "$app" > .env
)
```

```sh
docker compose up -d --wait postgres
docker compose ps
./gradlew -q bootRun --args='--spring.profiles.active=db-check'
./gradlew -q bootRun --args='--spring.profiles.active=postgres'
```

### Подключение из Spring Boot

- [Профиль `postgres`](src/main/resources/application-postgres.yaml) включает JDBC и пул HikariCP. При запуске из корня проекта Spring загружает локальный `.env` как файл свойств. Для подключения используется `TENDERBOT_DB_PASSWORD`. Эту переменную также можно задать в окружении без файла.
- [Профиль `db-check`](src/main/resources/application.yaml#L4) подключается с теми же настройками и запускает [один SELECT через JdbcClient](src/main/kotlin/ru/tenderbot/app/DatabaseCheck.kt#L13). В консоли появятся версия PostgreSQL, база `tenderbot`, роль `tenderbot` и схема `public`. [Flyway при этой проверке отключён](src/main/resources/application.yaml#L40). После проверки приложение закрывает пул и завершается. При ошибке подключения команда завершается с ненулевым кодом.

Для сравнения можно выполнить запрос напрямую внутри контейнера.

```sh
docker compose exec postgres psql -U tenderbot -d tenderbot -c 'SELECT current_database(), current_user;'
```

[Compose](compose.yaml) публикует порт только на `127.0.0.1:5433`. В IntelliJ IDEA откройте **Database → New → Data Source → PostgreSQL**. База и пользователь — `tenderbot`, пароль — значение `TENDERBOT_DB_PASSWORD` из локального `.env`. Для проверки нажмите **Test Connection**.

При создании пустого тома [init.sql](docker/postgres/init.sql) назначает роль `tenderbot` владельцем базы без прав суперпользователя. Пароль администратора нужен только для настройки PostgreSQL. Изменение `.env` само по себе не меняет пароли в существующей базе.

Для остановки используйте `docker compose stop postgres`. Именованный том `postgres_data` сохраняет данные между запусками. Команда `docker compose down -v` удаляет том вместе с данными.

### Миграции Flyway

При запуске с профилем `postgres` [Spring Boot вызывает Flyway](https://docs.spring.io/spring-boot/how-to/data-initialization.html). До выполнения локального примера Flyway проверяет историю и применяет новые скрипты из [db/migration](src/main/resources/db/migration). [V1](src/main/resources/db/migration/V1__create_tenders_and_documents.sql) создаёт таблицы `tenders`, `lots`, `notice_snapshots`, `lot_rows`, `attachments` и `document_versions`.

Проверить историю можно в консоли IntelliJ IDEA для базы `tenderbot`.

```sql
SELECT version, script, checksum, installed_on, success
FROM public.flyway_schema_history
ORDER BY installed_rank;
```

Для V1 ожидается одна успешная запись. Повторный запуск с теми же скриптами оставит её без изменений. Flyway [сохраняет контрольную сумму](https://documentation.red-gate.com/flyway/flyway-concepts/migrations/versioned-migrations), поэтому применённую миграцию оставляем как есть. Изменения схемы добавляем следующим файлом вида `V2__description.sql`.

### Spring Data JDBC

[TenderRow](src/main/kotlin/ru/tenderbot/data/jdbc/TenderRow.kt#L6) описывает строку `tenders`. По [правилам маппинга](https://docs.spring.io/spring-data/relational/reference/jdbc/mapping.html) `primaryPlatform` соответствует `primary_platform`, а `purchaseNumber` — `purchase_number`. [TenderRepository](src/main/kotlin/ru/tenderbot/data/jdbc/TenderRepository.kt#L5) наследует `save` и `findById` от `CrudRepository`. Условие поиска по площадке и номеру Spring Data [строит из имени метода](https://docs.spring.io/spring-data/relational/reference/jdbc/query-methods.html).

Для [проверки](src/test/kotlin/ru/tenderbot/data/jdbc/TenderRepositoryTest.kt#L24) запустите Docker и выполните `./gradlew jdbcTest --rerun`. [Testcontainers](https://java.testcontainers.org/modules/databases/postgres/) поднимает отдельную PostgreSQL, а Flyway создаёт схему. Поднимать Compose и заполнять локальный `.env` для этой команды не требуется. В выводе ищите `Executing prepared SQL statement` и строки с результатами чтения. Уровень `DEBUG` для `JdbcTemplate` включён только в тестах репозитория.

1. `save` нового объекта с `id = null` выполняет `INSERT`. Берём возвращённый объект с присвоенным ID.
2. Читаем запись по ID и по паре `eis / 007`. Для другой площадки поиск возвращает `null`.
3. Копируем прочитанный объект с номером `008`, сохраняя ID. `save` выполняет `UPDATE` по ID. Проверяем, что старая пара больше не находится и в таблице осталась одна строка.

Смена номера — учебный пример. Если повторно передать в [save](https://docs.spring.io/spring-data/relational/reference/jdbc/entity-persistence.html) объект с `id = null`, Spring Data JDBC снова попытается выполнить `INSERT`. Для уже существующей пары площадки и номера это нарушит [ограничение UNIQUE](src/main/resources/db/migration/V1__create_tenders_and_documents.sql#L7).

### UPSERT и дедупликация закупок

Для импорта одной закупки используем [TenderRepository.upsert](src/main/kotlin/ru/tenderbot/data/jdbc/TenderUpsert.kt#L9). Операция возвращает `Long` — ID новой или существующей закупки.

```kotlin
val tenderId: Long? = lot.tenderKey?.let(repository::upsert)
```

[TenderKey](src/main/kotlin/ru/tenderbot/domain/model/TenderKey.kt#L10) состоит из кода первичной площадки и номера закупки. Убираем внешние пробелы, сохраняем регистр и ведущие нули. Два источника с одной парой `eis / 007` получают один ID. Пары `other / 007` и `eis / 7` обозначают другие закупки. Без подтверждённой пары ключ равен `null`, поэтому пример пропускает запись. [Номер лота нужен только для идентификации лота](src/main/kotlin/ru/tenderbot/domain/model/TenderLot.kt#L41).

В `tenders` есть только ID и поля ключа. Поэтому [реализация](src/main/kotlin/ru/tenderbot/data/jdbc/TenderUpsert.kt#L14) при повторе получает существующий ID без фиктивного обновления.

1. [INSERT ... ON CONFLICT DO NOTHING RETURNING id](https://www.postgresql.org/docs/17/sql-insert.html) возвращает ID при вставке. При совпадении ключа результат пуст.
2. При конфликте выполняем отдельный `SELECT`. На уровне [READ COMMITTED](https://www.postgresql.org/docs/17/transaction-iso.html#XACT-READ-COMMITTED) он видит уже зафиксированную вставку соседней транзакции. [FOR KEY SHARE](https://www.postgresql.org/docs/17/explicit-locking.html#LOCKING-ROWS) защищает найденный ключ от удаления и изменения до конца транзакции. Если строка исчезла между запросами, повторяем операцию один раз.

[Тест повторного импорта](src/test/kotlin/ru/tenderbot/data/jdbc/TenderRepositoryTest.kt#L50) проверяет ID и неизменность версии строки. [Тест конкуренции](src/test/kotlin/ru/tenderbot/data/jdbc/TenderRepositoryTest.kt#L80) проверяет оба исхода первой транзакции — `COMMIT` и `ROLLBACK`. Пропуски в ID при конфликте или откате [допустимы в PostgreSQL](https://www.postgresql.org/docs/17/functions-sequence.html).

## Поиск через СпросРадар

```sh
./gradlew -q bootRun --args='--sprosradar'
```

[Клиент](src/main/kotlin/ru/tenderbot/data/source/sprosradar/SprosRadarClient.kt) запрашивает открытые закупки по 223-ФЗ через `GET /api/tenders` без ключа и cookies. Обычный поиск читает все страницы, [фильтрует ссылки](src/main/kotlin/ru/tenderbot/data/PublicLinks.kt#L13) и выводит лоты после успешного завершения.

Флаг `--raw` выводит исходный JSON первой страницы без фильтрации. Ответ может содержать курсор и временные ссылки. Не публикуйте его целиком в логах или отчётах об ошибках.

В [application.yaml](src/main/resources/application.yaml) заданы фраза «мобильного приложения», бюджет 100 000–500 000 ₽ и размер страницы 20 извещений. Настройки можно переопределить на один запуск.

```sh
./gradlew -q bootRun --args='--sprosradar --tenderbot.sprosradar.query=Android'
./gradlew -q bootRun --args='--sprosradar --raw'
```

### Сохранение снимков

При запущенной локальной PostgreSQL из корня проекта выполните команду ниже. Она обращается к API и записывает результат в `tenderbot`.

```sh
./gradlew -q bootRun --args='--spring.profiles.active=postgres --sprosradar --save'
```

Поиск без `--save` оставляет данные в базе без изменений. Флаг `--raw` несовместим с сохранением. [Команда импорта](src/main/kotlin/ru/tenderbot/app/ExportDemo.kt#L25) сначала получает все страницы. Затем [каждое извещение](src/main/kotlin/ru/tenderbot/data/jdbc/NoticeSnapshotRepository.kt#L29) записывается в отдельной транзакции. Если запись одного извещения завершится ошибкой, ранее сохранённые извещения останутся в базе.

В консоли отдельно показаны число новых снимков и результат сравнения с текущими данными. [Правила расчёта content_hash](docs/database/README.md#как-сравниваем-снимки) объясняют, почему новый вариант той же редакции даёт `REVIEW`. Сохраняются названия и доступные для записи ссылки на документы. Файлы команда не скачивает.

Посмотреть историю в SQL-консоли IntelliJ IDEA можно так.

```sql
SELECT s.id, t.primary_platform, s.reported_number, s.source, s.source_version,
       s.price, s.currency, s.is_current, s.first_seen_at, s.last_seen_at,
       encode(s.content_hash, 'hex') AS content_hash,
       (SELECT count(*) FROM lot_rows WHERE snapshot_id = s.id) AS lot_count,
       (SELECT count(*) FROM attachments WHERE snapshot_id = s.id) AS document_count
FROM notice_snapshots s
LEFT JOIN tenders t ON t.id = s.tender_id
ORDER BY s.first_seen_at DESC, s.id DESC
LIMIT 20;
```

Для проверки без обращения к СпросРадару запустите `./gradlew jdbcTest --rerun`. В [тесте импорта](src/test/kotlin/ru/tenderbot/app/NoticeImportTest.kt#L27) ответы API заданы локально, а SQL выполняется в отдельной PostgreSQL.

### Страницы, ошибки и лимиты

- [Пагинация](src/main/kotlin/ru/tenderbot/data/source/sprosradar/SprosRadarPagination.kt) передаёт `next_cursor` в параметр `cursor` без изменения фильтров. При `409 restart_search`, смене `data_version` или `cursor_rebased=true` клиент один раз начинает поиск заново. Повторный курсор, превышение глубины и расхождение с точным количеством извещений завершают поиск с ошибкой. Частичная выдача не возвращается.
- [Повторы](src/main/kotlin/ru/tenderbot/data/source/sprosradar/SprosRadarClient.kt) применяются к одной странице. По умолчанию `max-attempts: 3` включает первый GET. При таймауте, обрыве соединения и HTTP 408, 500, 502, 503, 504 паузы составляют 1 и 2 секунды. Приоритет у `Retry-After`. Без него при `429` ждём минуту, при `503 search_data_preparing` — 5 секунд. Если сервер требует больше минуты, текущий запуск завершается с ошибкой без досрочного повтора.
- [Лимитер](src/main/kotlin/ru/tenderbot/data/source/sprosradar/SprosRadarRateLimiter.kt) учитывает каждый GET, включая повторы и `--raw`. В [песочнице](https://sprosradar.ru/api/docs/) доступны 10 запросов в минуту, 50 в сутки на IP и глубина до 200 извещений. При исчерпании суточной квоты поиск останавливается до сброса в 00:00 МСК. Счётчики хранятся в памяти клиента. После перезапуска или при общем IP остаток уточняется по заголовкам ответа.

## Как разбирается ответ

Spring передаёт JSON в Jackson. Kotlin-модуль создаёт [DTO страницы](src/main/kotlin/ru/tenderbot/data/source/sprosradar/dto/SearchResponseDto.kt) и [вложенные DTO](src/main/kotlin/ru/tenderbot/data/source/sprosradar/dto/TenderDto.kt) через конструкторы. Поле `results` обязательно. У поля `links` отсутствие или `null` означает, что состав вложений неизвестен, а `[]` — что список пуст. [Тесты на эти различия](src/test/kotlin/ru/tenderbot/data/source/sprosradar/SearchResponseDtoTest.kt) работают без сети.

[Маппер](src/main/kotlin/ru/tenderbot/data/source/sprosradar/SprosRadarMapper.kt) собирает [TenderNotice](src/main/kotlin/ru/tenderbot/domain/model/TenderNotice.kt#L9) с общими документами и списком лотов. Для вывода в консоль извещение разворачивается в `TenderLot`. Если разбивки нет, выводятся сведения об извещении без номера лота. Срок без часового пояса остаётся местным временем, а ID источника хранится отдельно от номера лота на первичной площадке.

## Как работает запуск

[Точка входа](src/main/kotlin/ru/tenderbot/TenderBotApplication.kt) запускает Spring Boot без веб-сервера. Spring передаёт [настройки сбора](src/main/kotlin/ru/tenderbot/app/config/CollectionProperties.kt) в `ExportDemo`, а [параметры СпросРадара](src/main/kotlin/ru/tenderbot/app/config/SprosRadarProperties.kt) и `RestClient.Builder` в `SprosRadarClient`.

По умолчанию интервал равен 12 часам. Эта команда меняет его на 45 минут только для текущего запуска.

```sh
./gradlew bootRun --args='--tenderbot.collection.interval=45m'
```
