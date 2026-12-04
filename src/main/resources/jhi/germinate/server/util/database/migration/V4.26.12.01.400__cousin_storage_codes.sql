/*
 * COUSIN: the database becomes the only source of the MCPD code descriptions shown and offered by the front.
 *
 * 1. `storage` (STORAGE): code table like `siteprotection` (V4.26.12.01.300), the id is the code and `storage` its
 *    description. `mcpd`.`storage` stays a TEXT column with several codes separated by ";" (no foreign key); this table
 *    is the domain its codes are checked against. 60 (Wild Population) is not an MCPD v2.1 code but germplasm use it.
 * 2. Descriptions of `biologicalstatus` (SAMPSTAT) as written in MCPD v2.1: two spelling mistakes of the original
 *    Germinate data (421 "inserion", 422 "Cytogenic") and 999 with its MCPD text, like 99 of `collectingsources`.
 *
 * Safe to run again: the table is only created when missing, existing codes are left as they are, the updates only set
 * the texts.
 * The version (4.26.12.01.400) is kept apart from the date versions of the official Germinate migrations.
 */

CREATE TABLE IF NOT EXISTS `storage` (
  `id` int NOT NULL COMMENT 'STORAGE code. Primary id for this table.',
  `storage` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL COMMENT 'Description of the STORAGE code.',
  `created_on` datetime NULL DEFAULT CURRENT_TIMESTAMP COMMENT 'When the record was created.',
  `updated_on` timestamp NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT 'When the record was updated. This may be different from the created on date if subsequent changes have been made to the underlying record.',
  PRIMARY KEY (`id`) USING BTREE
) ENGINE = InnoDB CHARACTER SET = utf8mb4 COLLATE = utf8mb4_general_ci COMMENT = 'STORAGE (MCPD v2.1): type of germplasm storage. Several codes are separated by a semicolon without space. The general codes (10, 20, ...) or the more specific ones (11, 12, 13) can be used.' ROW_FORMAT = Dynamic;

INSERT IGNORE INTO `storage` (`id`, `storage`) VALUES
  (10, 'Seed collection'),
  (11, 'Short term'),
  (12, 'Medium term'),
  (13, 'Long term'),
  (20, 'Field collection'),
  (30, 'In vitro collection'),
  (40, 'Cryopreserved collection'),
  (50, 'DNA collection'),
  (60, 'Wild Population'),
  (99, 'Other (Elaborate in REMARKS field)');

UPDATE `biologicalstatus` SET `sampstat` = 'Mutant (e.g. induced/insertion mutants, tilling populations)' WHERE `id` = 421;
UPDATE `biologicalstatus` SET `sampstat` = 'Cytogenetic stocks (e.g. chromosome addition/substitution, aneuploids, amphiploids)' WHERE `id` = 422;
UPDATE `biologicalstatus` SET `sampstat` = 'Other (Elaborate in REMARKS field)' WHERE `id` = 999;
