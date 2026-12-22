# TenderBot

TenderBot — Telegram-бот на Kotlin/JVM и Spring Boot для поиска коммерческих закупок и закупок по 223-ФЗ в сфере мобильной разработки. В приоритете Android, iOS, Kotlin Multiplatform и Telegram Mini Apps.

Проект в разработке. [Локальный пример](src/main/kotlin/ru/tenderbot/app/ExportDemo.kt) выбирает открытую CSV-выгрузку, выводит настройки и завершается. Сбор по расписанию, запросы к площадкам и отправка в Telegram пока не подключены.

## Запуск

Требуется [JDK 21](build.gradle.kts#L14). Запускайте команды из корня проекта.

```sh
./gradlew bootRun    # Запустить пример, также работает ./gradlew run
./gradlew test       # Запустить тесты
```

## Как работает запуск

[Точка входа](src/main/kotlin/ru/tenderbot/TenderBotApplication.kt) запускает Spring Boot без веб-сервера. Spring читает [application.yaml](src/main/resources/application.yaml), создаёт [CollectionProperties](src/main/kotlin/ru/tenderbot/app/config/CollectionProperties.kt) и передаёт настройки в конструктор `ExportDemo`.

По умолчанию интервал равен 12 часам. Эта команда меняет его на 45 минут только для текущего запуска.

```sh
./gradlew bootRun --args='--tenderbot.collection.interval=45m'
```
