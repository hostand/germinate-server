-- COUSIN: the observation date of a trait that has none in the database, in a template only (templateitems row with
-- dateof_phenotype_id: the trait it is the date of). Named "<trait name> Observation Date" / "<short name>_OD", date; the
-- date trait itself is created only when the Excel is imported. Exactly one of phenotype_id, climate_id,
-- dateof_phenotype_id per row (RESTRICT, as phenotype_id: the CHECK allows no other referential action).
-- Rollback: dev/backups/rollback_V4.26.12.18.300_template_observation_dates.sql

ALTER TABLE `templateitems`
  ADD COLUMN `dateof_phenotype_id` int NULL DEFAULT NULL COMMENT 'Foreign key to phenotypes: the trait whose observation date this is, a date column of this template only (the trait has none in the database yet).' AFTER `phenotype_id`,
  ADD UNIQUE KEY `template_dateof` (`template_id`, `dateof_phenotype_id`) USING BTREE,
  ADD KEY `dateof_phenotype_id` (`dateof_phenotype_id`) USING BTREE,
  ADD CONSTRAINT `templateitems_ibfk_4` FOREIGN KEY (`dateof_phenotype_id`) REFERENCES `phenotypes` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT;

ALTER TABLE `templateitems` DROP CHECK `templateitems_chk_1`;

ALTER TABLE `templateitems` ADD CONSTRAINT `templateitems_chk_1` CHECK (((`phenotype_id` IS NOT NULL) + (`climate_id` IS NOT NULL) + (`dateof_phenotype_id` IS NOT NULL)) = 1);
