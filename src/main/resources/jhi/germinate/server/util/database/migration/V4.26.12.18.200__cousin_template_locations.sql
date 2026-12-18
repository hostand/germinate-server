-- COUSIN: the locations of a template kept in the template (option A, 2026-12-18): an existing location (location_id)
-- or one only named here (site_name, with its country, coordinates and elevation when known). A location named here
-- reaches the locations table only when the Excel of the template is imported (the LOCATION sheet). position: the
-- order chosen. A location or a name in every row: checked by the code (MySQL refuses a CHECK on a column with a
-- foreign key action).
ALTER TABLE `templatelocations`
  MODIFY COLUMN `location_id` int NULL,
  ADD COLUMN `site_name` varchar(255) NULL AFTER `location_id`,
  ADD COLUMN `country_id` int NULL AFTER `site_name`,
  ADD COLUMN `latitude` decimal(64, 10) NULL AFTER `country_id`,
  ADD COLUMN `longitude` decimal(64, 10) NULL AFTER `latitude`,
  ADD COLUMN `elevation` decimal(64, 10) NULL AFTER `longitude`,
  ADD COLUMN `position` int NOT NULL DEFAULT 0 AFTER `elevation`,
  ADD CONSTRAINT `templatelocations_ibfk_country` FOREIGN KEY (`country_id`) REFERENCES `countries` (`id`) ON DELETE SET NULL ON UPDATE CASCADE;
