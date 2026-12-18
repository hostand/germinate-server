/*
 * COUSIN: upload templates kept in the database, for trials (traits) and climate data (climates); genotype later.
 * Only data curators and administrators use them. A template is public (every data curator sees and downloads it) or
 * private (its creator, the administrators and the users and user groups given a permission); only its creator and the
 * administrators change it.
 * - templates: its data type (datasettypes: 3 trials, 5 climate), name, description, state; for trials the optional
 *   columns of the DATA sheet (Line/Phenotype, Rep, Treatment and Location are always there): Row, Column and Block
 *   pre-loaded, Latitude, Longitude and Elevation only used when the template has locations.
 * - templateitems: its traits or climates in the order of their columns (position), each one with a foreign key
 *   (one column per kind, exactly one filled): a trait or climate in a template can't be deleted. "required" only
 *   paints the empty cells of the Excel red with a message; the upload does not refuse them.
 * - templatelocations: the locations written in the LOCATION sheet beforehand (none is fine).
 * - templatepermissions: who sees a private template (as datasetpermissions).
 */
CREATE TABLE IF NOT EXISTS `templates`  (
  `id` int NOT NULL AUTO_INCREMENT COMMENT 'Primary id for this table. This uniquely identifies the row.',
  `datasettype_id` int NOT NULL COMMENT 'Foreign key to datasettypes: what the template uploads (3 trials, 5 climate).',
  `name` varchar(255) NOT NULL COMMENT 'The name of the template.',
  `description` text NULL COMMENT 'Describes the template.',
  `templatestate_id` int NOT NULL DEFAULT 2 COMMENT 'Foreign key to datasetstates: public (1) or private (2), as the datasets; never hidden.',
  `has_row` tinyint(1) NOT NULL DEFAULT 1 COMMENT 'Trials: the Row column is in the DATA sheet.',
  `has_column` tinyint(1) NOT NULL DEFAULT 1 COMMENT 'Trials: the Column column is in the DATA sheet.',
  `has_block` tinyint(1) NOT NULL DEFAULT 1 COMMENT 'Trials: the Block column is in the DATA sheet.',
  `has_latitude` tinyint(1) NOT NULL DEFAULT 1 COMMENT 'Trials: the Latitude column is in the DATA sheet, when the template has locations.',
  `has_longitude` tinyint(1) NOT NULL DEFAULT 1 COMMENT 'Trials: the Longitude column is in the DATA sheet, when the template has locations.',
  `has_elevation` tinyint(1) NOT NULL DEFAULT 1 COMMENT 'Trials: the Elevation column is in the DATA sheet, when the template has locations.',
  `created_by` int NULL DEFAULT NULL COMMENT 'The user (Gatekeeper id) who created the template: with the administrators, the only one changing it.',
  `created_on` datetime NULL DEFAULT CURRENT_TIMESTAMP COMMENT 'When the record was created.',
  `updated_on` timestamp NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT 'When the template or its items, locations or permissions last changed (set by the code for these).',
  PRIMARY KEY (`id`) USING BTREE,
  INDEX `datasettype_id`(`datasettype_id`) USING BTREE,
  INDEX `templatestate_id`(`templatestate_id`) USING BTREE,
  INDEX `created_by`(`created_by`) USING BTREE,
  CONSTRAINT `templates_ibfk_1` FOREIGN KEY (`datasettype_id`) REFERENCES `datasettypes` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT `templates_ibfk_2` FOREIGN KEY (`templatestate_id`) REFERENCES `datasetstates` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT `templates_chk_1` CHECK (`datasettype_id` IN (3, 5)),
  CONSTRAINT `templates_chk_2` CHECK (`templatestate_id` IN (1, 2))
) ENGINE = InnoDB CHARACTER SET = utf8mb4 COLLATE = utf8mb4_general_ci COMMENT = 'COUSIN: upload templates of trials and climate data.' ROW_FORMAT = Dynamic;

CREATE TABLE IF NOT EXISTS `templateitems`  (
  `id` int NOT NULL AUTO_INCREMENT COMMENT 'Primary id for this table. This uniquely identifies the row.',
  `template_id` int NOT NULL COMMENT 'Foreign key to templates (templates.id).',
  `phenotype_id` int NULL DEFAULT NULL COMMENT 'Foreign key to phenotypes: the trait of a trials template (its observation date comes with it).',
  `climate_id` int NULL DEFAULT NULL COMMENT 'Foreign key to climates: the climate of a climate template.',
  `position` int NOT NULL COMMENT 'The order of its column in the DATA sheet, among the items of the template.',
  `required` tinyint(1) NOT NULL DEFAULT 0 COMMENT 'Empty cells painted red with a message in the Excel; only a warning.',
  `created_on` datetime NULL DEFAULT CURRENT_TIMESTAMP COMMENT 'When the record was created.',
  `updated_on` timestamp NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT 'When the record was updated.',
  PRIMARY KEY (`id`) USING BTREE,
  UNIQUE INDEX `template_phenotype`(`template_id`, `phenotype_id`) USING BTREE,
  UNIQUE INDEX `template_climate`(`template_id`, `climate_id`) USING BTREE,
  INDEX `phenotype_id`(`phenotype_id`) USING BTREE,
  INDEX `climate_id`(`climate_id`) USING BTREE,
  CONSTRAINT `templateitems_ibfk_1` FOREIGN KEY (`template_id`) REFERENCES `templates` (`id`) ON DELETE CASCADE ON UPDATE CASCADE,
  CONSTRAINT `templateitems_ibfk_2` FOREIGN KEY (`phenotype_id`) REFERENCES `phenotypes` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT `templateitems_ibfk_3` FOREIGN KEY (`climate_id`) REFERENCES `climates` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT `templateitems_chk_1` CHECK ((`phenotype_id` IS NULL) <> (`climate_id` IS NULL))
) ENGINE = InnoDB CHARACTER SET = utf8mb4 COLLATE = utf8mb4_general_ci COMMENT = 'COUSIN: the traits or climates of a template, in the order of their columns.' ROW_FORMAT = Dynamic;

CREATE TABLE IF NOT EXISTS `templatelocations`  (
  `id` int NOT NULL AUTO_INCREMENT COMMENT 'Primary id for this table. This uniquely identifies the row.',
  `template_id` int NOT NULL COMMENT 'Foreign key to templates (templates.id).',
  `location_id` int NOT NULL COMMENT 'Foreign key to locations: written in the LOCATION sheet beforehand.',
  `created_on` datetime NULL DEFAULT CURRENT_TIMESTAMP COMMENT 'When the record was created.',
  `updated_on` timestamp NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT 'When the record was updated.',
  PRIMARY KEY (`id`) USING BTREE,
  UNIQUE INDEX `template_location`(`template_id`, `location_id`) USING BTREE,
  INDEX `location_id`(`location_id`) USING BTREE,
  CONSTRAINT `templatelocations_ibfk_1` FOREIGN KEY (`template_id`) REFERENCES `templates` (`id`) ON DELETE CASCADE ON UPDATE CASCADE,
  CONSTRAINT `templatelocations_ibfk_2` FOREIGN KEY (`location_id`) REFERENCES `locations` (`id`) ON DELETE CASCADE ON UPDATE CASCADE
) ENGINE = InnoDB CHARACTER SET = utf8mb4 COLLATE = utf8mb4_general_ci COMMENT = 'COUSIN: the locations a template writes in its LOCATION sheet.' ROW_FORMAT = Dynamic;

CREATE TABLE IF NOT EXISTS `templatepermissions`  (
  `id` int NOT NULL AUTO_INCREMENT COMMENT 'Primary id for this table. This uniquely identifies the row.',
  `template_id` int NOT NULL COMMENT 'Foreign key to templates (templates.id).',
  `user_id` int NULL DEFAULT NULL COMMENT 'Foreign key to Gatekeeper users (Gatekeeper users id).',
  `group_id` int NULL DEFAULT NULL COMMENT 'Foreign key to usergroups table.',
  `created_on` datetime NULL DEFAULT CURRENT_TIMESTAMP COMMENT 'When the record was created.',
  `updated_on` timestamp NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT 'When the record was updated.',
  PRIMARY KEY (`id`) USING BTREE,
  INDEX `template_id`(`template_id`) USING BTREE,
  INDEX `user_id`(`user_id`) USING BTREE,
  INDEX `group_id`(`group_id`) USING BTREE,
  CONSTRAINT `templatepermissions_ibfk_1` FOREIGN KEY (`template_id`) REFERENCES `templates` (`id`) ON DELETE CASCADE ON UPDATE CASCADE,
  CONSTRAINT `templatepermissions_ibfk_2` FOREIGN KEY (`group_id`) REFERENCES `usergroups` (`id`) ON DELETE CASCADE ON UPDATE CASCADE
) ENGINE = InnoDB CHARACTER SET = utf8mb4 COLLATE = utf8mb4_general_ci COMMENT = 'COUSIN: which users and user groups can see which private templates (as datasetpermissions).' ROW_FORMAT = Dynamic;
