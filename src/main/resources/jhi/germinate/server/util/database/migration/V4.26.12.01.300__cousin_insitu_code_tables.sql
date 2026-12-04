/*
 * COUSIN: code tables of the in-situ descriptors (CWRI v.1), like `biologicalstatus` (SAMPSTAT) and `collectingsources`
 * (COLLSRC): the id is the code and the second column its description.
 *   - siteprotection   (SITEPROT):   legal or official protection of the occurrence site
 *   - populationsource (POPSRC):     habitat of the occurrence site of the population(s)
 *   - consaction       (CONSACTION): conservation actions in place for the population (IUCN classification scheme)
 * The values of the germplasm are still additional attributes (attributedata); these tables are the domains their codes
 * are checked against.
 * The ids have no AUTO_INCREMENT (as `mlsstatus`): SITEPROT and CONSACTION have the code 0, which an AUTO_INCREMENT
 * column would turn into a new id.
 * Same codes and descriptions as src/mixins/mcpd.js of the front (MCPD_SITEPROT, MCPD_POPSRC, MCPD_CONSACTION).
 * Safe to run again: the tables are only created when missing and existing codes are left as they are.
 * The version (4.26.12.01.300) is kept apart from the date versions of the official Germinate migrations.
 */

CREATE TABLE IF NOT EXISTS `siteprotection` (
  `id` int NOT NULL COMMENT 'SITEPROT code. Primary id for this table.',
  `siteprot` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL COMMENT 'Description of the SITEPROT code.',
  `created_on` datetime NULL DEFAULT CURRENT_TIMESTAMP COMMENT 'When the record was created.',
  `updated_on` timestamp NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT 'When the record was updated. This may be different from the created on date if subsequent changes have been made to the underlying record.',
  PRIMARY KEY (`id`) USING BTREE
) ENGINE = InnoDB CHARACTER SET = utf8mb4 COLLATE = utf8mb4_general_ci COMMENT = 'SITEPROT (CWRI v.1): indicates whether the site is protected under any legal or official protection. Several codes are separated by a semicolon.' ROW_FORMAT = Dynamic;

INSERT IGNORE INTO `siteprotection` (`id`, `siteprot`) VALUES
  (0, 'Not protected'),
  (1, 'Strict nature reserve'),
  (2, 'Wilderness area'),
  (3, 'National park'),
  (4, 'Natural monument or feature'),
  (5, 'Habitat/species management area'),
  (6, 'Protected landscape/seascape'),
  (7, 'Protected area with sustainable use of natural resources'),
  (8, 'Other effective conservation measures (OECM)');

CREATE TABLE IF NOT EXISTS `populationsource` (
  `id` int NOT NULL COMMENT 'POPSRC code. Primary id for this table.',
  `popsrc` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL COMMENT 'Description of the POPSRC code.',
  `created_on` datetime NULL DEFAULT CURRENT_TIMESTAMP COMMENT 'When the record was created.',
  `updated_on` timestamp NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT 'When the record was updated. This may be different from the created on date if subsequent changes have been made to the underlying record.',
  PRIMARY KEY (`id`) USING BTREE
) ENGINE = InnoDB CHARACTER SET = utf8mb4 COLLATE = utf8mb4_general_ci COMMENT = 'POPSRC (CWRI v.1): habitat of the occurrence site of the population(s). The general codes (10, 20, 60) or the more specific ones (11, 12, ...) can be used.' ROW_FORMAT = Dynamic;

INSERT IGNORE INTO `populationsource` (`id`, `popsrc`) VALUES
  (10, 'Wild'),
  (11, 'Forest or woodland'),
  (12, 'Shrubland'),
  (13, 'Grassland'),
  (14, 'Desert or tundra'),
  (15, 'Aquatic habitat'),
  (20, 'Farm or cultivated area'),
  (21, 'Field'),
  (22, 'Orchard'),
  (23, 'Backyard, kitchen or home garden'),
  (24, 'Fallow land'),
  (25, 'Pasture'),
  (28, 'Park'),
  (60, 'Weedy, disturbed or ruderal habitat'),
  (61, 'Roadside'),
  (62, 'Field margin'),
  (99, 'Other');

CREATE TABLE IF NOT EXISTS `consaction` (
  `id` int NOT NULL COMMENT 'CONSACTION code. Primary id for this table.',
  `consaction` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL COMMENT 'Description of the CONSACTION code.',
  `created_on` datetime NULL DEFAULT CURRENT_TIMESTAMP COMMENT 'When the record was created.',
  `updated_on` timestamp NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT 'When the record was updated. This may be different from the created on date if subsequent changes have been made to the underlying record.',
  PRIMARY KEY (`id`) USING BTREE
) ENGINE = InnoDB CHARACTER SET = utf8mb4 COLLATE = utf8mb4_general_ci COMMENT = 'CONSACTION (CWRI v.1): conservation actions in place for the population, IUCN classification scheme. Several codes are separated by a semicolon without space.' ROW_FORMAT = Dynamic;

INSERT IGNORE INTO `consaction` (`id`, `consaction`) VALUES
  (0, 'No conservation actions'),
  (1, 'Monitoring and Planning'),
  (2, 'Land/Water Protection and Management'),
  (3, 'Species Management'),
  (4, 'Education and Legislation'),
  (5, 'Managed as part of a CWR genetic reserve'),
  (99, 'Other');
