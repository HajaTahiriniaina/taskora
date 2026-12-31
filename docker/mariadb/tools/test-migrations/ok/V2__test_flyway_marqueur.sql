-- Migration de TEST (SC-PROD-401, 402, 404) : montée sur /taskora/migrations par les tests, jamais dans l'image.
-- Version « corrigée » de ../echec/ : même nom, pour le rejeu après « repair ».
CREATE TABLE IF NOT EXISTS `test_flyway_partiel` (`id` int(11) NOT NULL, PRIMARY KEY (`id`));
CREATE TABLE `test_flyway_marqueur` (`id` int(11) NOT NULL AUTO_INCREMENT, `n` int(11) NOT NULL, PRIMARY KEY (`id`));
-- Une ligne par application : la migration ne doit s'appliquer qu'une fois.
INSERT INTO `test_flyway_marqueur` (`n`) VALUES (1);
ALTER TABLE `board` ADD COLUMN `test_flyway_note` varchar(40) DEFAULT NULL;
