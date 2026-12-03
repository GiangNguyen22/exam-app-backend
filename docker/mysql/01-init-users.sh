#!/bin/bash
set -e

# =============================================================================
# SCRIPT DOCKER ENTRYPOINT: Tự động khởi tạo và phân quyền CSDL MySQL
# Bắt buộc truyền mật khẩu qua biến môi trường (Fail-fast, không dùng fallback).
# =============================================================================

: "${MYSQL_ROOT_PASSWORD:?Error: MYSQL_ROOT_PASSWORD must be configured}"
APP_USER="${MYSQL_APP_USER:-exam_app}"
APP_PASS="${MYSQL_APP_PASSWORD:?Error: MYSQL_APP_PASSWORD must be configured}"
DB_NAME="${MYSQL_DATABASE:-school_exam_db}"

echo "[INFO] Dang khoi tao phan quyen CSDL cho database: ${DB_NAME}"

mysql -u root -p"${MYSQL_ROOT_PASSWORD}" <<-EOSQL
    CREATE DATABASE IF NOT EXISTS \`${DB_NAME}\` CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;

    -- 1. Tai khoan Backend Application (PoLP - khong co DROP DATABASE/TRUNCATE)
    CREATE USER IF NOT EXISTS '${APP_USER}'@'%' IDENTIFIED BY '${APP_PASS}';
    GRANT SELECT, INSERT, UPDATE, DELETE, EXECUTE, CREATE, ALTER, INDEX, REFERENCES ON \`${DB_NAME}\`.* TO '${APP_USER}'@'%';
EOSQL

if [ -n "${MYSQL_REPORT_PASSWORD:-}" ]; then
    mysql -u root -p"${MYSQL_ROOT_PASSWORD}" <<-EOSQL
        CREATE USER IF NOT EXISTS 'exam_report'@'%' IDENTIFIED BY '${MYSQL_REPORT_PASSWORD}';
        GRANT SELECT ON \`${DB_NAME}\`.* TO 'exam_report'@'%';
EOSQL
fi

if [ -n "${MYSQL_DEPLOY_PASSWORD:-}" ]; then
    mysql -u root -p"${MYSQL_ROOT_PASSWORD}" <<-EOSQL
        CREATE USER IF NOT EXISTS 'exam_deploy'@'%' IDENTIFIED BY '${MYSQL_DEPLOY_PASSWORD}';
        GRANT ALL PRIVILEGES ON \`${DB_NAME}\`.* TO 'exam_deploy'@'%';
EOSQL
fi

mysql -u root -p"${MYSQL_ROOT_PASSWORD}" -e "FLUSH PRIVILEGES;"

echo "[INFO] Da khoi tao xong phan quyen CSDL cho ${APP_USER}"
