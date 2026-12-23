-- Только при инициализации пустого тома. Схему приложения будет создавать Flyway.
\set db_password `cat /run/secrets/tenderbot_password`
CREATE ROLE tenderbot LOGIN PASSWORD :'db_password';
ALTER DATABASE tenderbot OWNER TO tenderbot;
