#!/bin/sh
# Runs once, when the MySQL data volume is first created (docker-entrypoint-initdb.d).
# One database per service that uses MySQL; MYSQL_DATABASE (order_db) is created by the image itself.
# For an existing volume, run the same statements once by hand (see docs/AUTH_SERVICE.md).
set -e
mysql -uroot -p"$MYSQL_ROOT_PASSWORD" <<SQL
CREATE DATABASE IF NOT EXISTS auth_db;
CREATE DATABASE IF NOT EXISTS payment_db;
GRANT ALL PRIVILEGES ON auth_db.* TO '$MYSQL_USER'@'%';
GRANT ALL PRIVILEGES ON payment_db.* TO '$MYSQL_USER'@'%';
FLUSH PRIVILEGES;
SQL
