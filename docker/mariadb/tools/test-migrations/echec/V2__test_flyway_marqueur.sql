-- Migration de TEST en échec (SC-PROD-404) : la première instruction passe, la seconde échoue (le DDL MariaDB
-- n'est pas transactionnel).
CREATE TABLE IF NOT EXISTS `test_flyway_partiel` (`id` int(11) NOT NULL, PRIMARY KEY (`id`));
ALTER TABLE `test_flyway_table_absente` ADD COLUMN `x` int(11);
