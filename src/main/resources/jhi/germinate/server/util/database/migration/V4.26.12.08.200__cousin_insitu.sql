/*
 * COUSIN: ex-situ and in-situ germplasm (MCPD v2.1, EURISCO in situ CWR descriptors 2025-01-14).
 *
 * 1. conservation (E Ex-situ, I In-situ) and germinatebase.conservation, NOT NULL DEFAULT 'E': every germplasm there is
 *    (and every one made by code that doesn't know the column: importer, BrAPI) is ex-situ, the Germinate default.
 * 2. mcpd: the EURISCO descriptors NICODE, ACCEURL, AEGISSTAT, HISTORIC and the in-situ ones INSTNAME, LIAISONCODE,
 *    LIAISONNAME, all NULL by default (older data stays valid).
 * 3. POPSRC, SITEPROT, CONSACTION (several codes each): link tables to their code tables (populationsource,
 *    siteprotection, consaction), one row per germplasm and code.
 * 4. mcpddescriptors: name and description of every descriptor, ex-situ and in-situ (the in-situ ones when they differ),
 *    its value type, code table and whether it takes several values (";"). English only.
 * 5. Code descriptions as in the EURISCO in situ standard (99 of POPSRC and CONSACTION, 60 of STORAGE).
 * 6. The values kept so far as additional attributes of germplasm (NICODE, ACCEURL, AEGISSTAT, HISTORIC, INSTNAME,
 *    LIAISONCODE, LIAISONNAME, POPSRC, SITEPROT, CONSACTION) are moved to the columns / link tables (the latest value of
 *    a germplasm when it has several), copied to cousin_attributedata_backup, then removed with their attributes.
 *    (The COUSIN IN-SITU marker attribute is not part of any standard: it is left as it is here.)
 * Safe to run again. The version (4.26.12.08.200) is kept apart from the date versions of the official migrations.
 */

-- 1. Conservation

CREATE TABLE IF NOT EXISTS `conservation` (
  `id` char(1) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL COMMENT 'Conservation code: E (ex-situ) or I (in-situ). Primary id for this table.',
  `conservation` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL COMMENT 'Name of the conservation type.',
  `description` text CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NULL COMMENT 'Description of the conservation type.',
  `created_on` datetime NULL DEFAULT CURRENT_TIMESTAMP COMMENT 'When the record was created.',
  `updated_on` timestamp NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT 'When the record was updated.',
  PRIMARY KEY (`id`) USING BTREE
) ENGINE = InnoDB CHARACTER SET = utf8mb4 COLLATE = utf8mb4_general_ci COMMENT = 'Conservation types of germplasm: ex-situ (accessions kept in a collection) or in-situ (populations in their natural habitat).' ROW_FORMAT = Dynamic;

INSERT IGNORE INTO `conservation` (`id`, `conservation`, `description`) VALUES
  ('E', 'Ex-situ', 'Preserving plants outside their natural environments in artificial settings (genebanks, collections).'),
  ('I', 'In-situ', 'Protecting and managing plant species directly within their natural habitats (crop wild relative populations).');

SET @exists = (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'germinatebase' AND COLUMN_NAME = 'conservation');
SET @sql = IF(@exists = 0, 'ALTER TABLE `germinatebase` ADD COLUMN `conservation` char(1) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL DEFAULT ''E'' COMMENT ''Conservation type (conservation table): E ex-situ, I in-situ.'', ADD INDEX `germinatebase_conservation` (`conservation`), ADD CONSTRAINT `germinatebase_conservation_fk` FOREIGN KEY (`conservation`) REFERENCES `conservation` (`id`) ON DELETE RESTRICT ON UPDATE CASCADE', 'SELECT 1');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 2. Columns of mcpd

SET @exists = (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'mcpd' AND COLUMN_NAME = 'nicode');
SET @sql = IF(@exists = 0, 'ALTER TABLE `mcpd` ADD COLUMN `nicode` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NULL DEFAULT NULL COMMENT ''NICODE (EURISCO): code identifying the National Inventory, the 3-letter ISO 3166-1 code of the country preparing it (exceptions agreed with EURISCO, such as NGB).''', 'SELECT 1');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @exists = (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'mcpd' AND COLUMN_NAME = 'instname');
SET @sql = IF(@exists = 0, 'ALTER TABLE `mcpd` ADD COLUMN `instname` text CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NULL COMMENT ''INSTNAME (EURISCO in situ): name and short address of the organization that manages the CWR population, when INSTCODE is DUMMY.''', 'SELECT 1');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @exists = (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'mcpd' AND COLUMN_NAME = 'liaisoncode');
SET @sql = IF(@exists = 0, 'ALTER TABLE `mcpd` ADD COLUMN `liaisoncode` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NULL DEFAULT NULL COMMENT ''LIAISONCODE (EURISCO in situ): FAO WIEWS code of the institution that can liaise between the organization managing the CWR population and the interested user.''', 'SELECT 1');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @exists = (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'mcpd' AND COLUMN_NAME = 'liaisonname');
SET @sql = IF(@exists = 0, 'ALTER TABLE `mcpd` ADD COLUMN `liaisonname` text CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NULL COMMENT ''LIAISONNAME (EURISCO in situ): name, and brief address, of the liaison institution.''', 'SELECT 1');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @exists = (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'mcpd' AND COLUMN_NAME = 'acceurl');
SET @sql = IF(@exists = 0, 'ALTER TABLE `mcpd` ADD COLUMN `acceurl` text CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NULL COMMENT ''ACCEURL (EURISCO): URL linking to additional data about the accession or population.''', 'SELECT 1');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @exists = (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'mcpd' AND COLUMN_NAME = 'aegisstat');
SET @sql = IF(@exists = 0, 'ALTER TABLE `mcpd` ADD COLUMN `aegisstat` tinyint NULL DEFAULT NULL COMMENT ''AEGISSTAT (EURISCO): 1 when the accession is registered in AEGIS (A European Genebank Integrated System), 0 when not.''', 'SELECT 1');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @exists = (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'mcpd' AND COLUMN_NAME = 'historic');
SET @sql = IF(@exists = 0, 'ALTER TABLE `mcpd` ADD COLUMN `historic` tinyint NULL DEFAULT NULL COMMENT ''HISTORIC (EURISCO): 1 when the record is historic (the accession is no longer maintained), 0 when not.''', 'SELECT 1');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 3. Link tables of the descriptors with several codes

CREATE TABLE IF NOT EXISTS `mcpd_popsrc` (
  `germinatebase_id` int NOT NULL COMMENT 'The germplasm (its mcpd record).',
  `code` int NOT NULL COMMENT 'Code of the populationsource table.',
  `created_on` datetime NULL DEFAULT CURRENT_TIMESTAMP COMMENT 'When the record was created.',
  PRIMARY KEY (`germinatebase_id`, `code`) USING BTREE,
  INDEX `mcpd_popsrc_code` (`code`) USING BTREE,
  CONSTRAINT `mcpd_popsrc_mcpd_fk` FOREIGN KEY (`germinatebase_id`) REFERENCES `mcpd` (`germinatebase_id`) ON DELETE CASCADE ON UPDATE CASCADE,
  CONSTRAINT `mcpd_popsrc_code_fk` FOREIGN KEY (`code`) REFERENCES `populationsource` (`id`) ON DELETE RESTRICT ON UPDATE CASCADE
) ENGINE = InnoDB CHARACTER SET = utf8mb4 COLLATE = utf8mb4_general_ci COMMENT = 'POPSRC (EURISCO in situ): habitats of the occurrence site of the population, one row per code.' ROW_FORMAT = Dynamic;

CREATE TABLE IF NOT EXISTS `mcpd_siteprot` (
  `germinatebase_id` int NOT NULL COMMENT 'The germplasm (its mcpd record).',
  `code` int NOT NULL COMMENT 'Code of the siteprotection table.',
  `created_on` datetime NULL DEFAULT CURRENT_TIMESTAMP COMMENT 'When the record was created.',
  PRIMARY KEY (`germinatebase_id`, `code`) USING BTREE,
  INDEX `mcpd_siteprot_code` (`code`) USING BTREE,
  CONSTRAINT `mcpd_siteprot_mcpd_fk` FOREIGN KEY (`germinatebase_id`) REFERENCES `mcpd` (`germinatebase_id`) ON DELETE CASCADE ON UPDATE CASCADE,
  CONSTRAINT `mcpd_siteprot_code_fk` FOREIGN KEY (`code`) REFERENCES `siteprotection` (`id`) ON DELETE RESTRICT ON UPDATE CASCADE
) ENGINE = InnoDB CHARACTER SET = utf8mb4 COLLATE = utf8mb4_general_ci COMMENT = 'SITEPROT (EURISCO in situ): legal or official protections of the site, one row per code.' ROW_FORMAT = Dynamic;

CREATE TABLE IF NOT EXISTS `mcpd_consaction` (
  `germinatebase_id` int NOT NULL COMMENT 'The germplasm (its mcpd record).',
  `code` int NOT NULL COMMENT 'Code of the consaction table.',
  `created_on` datetime NULL DEFAULT CURRENT_TIMESTAMP COMMENT 'When the record was created.',
  PRIMARY KEY (`germinatebase_id`, `code`) USING BTREE,
  INDEX `mcpd_consaction_code` (`code`) USING BTREE,
  CONSTRAINT `mcpd_consaction_mcpd_fk` FOREIGN KEY (`germinatebase_id`) REFERENCES `mcpd` (`germinatebase_id`) ON DELETE CASCADE ON UPDATE CASCADE,
  CONSTRAINT `mcpd_consaction_code_fk` FOREIGN KEY (`code`) REFERENCES `consaction` (`id`) ON DELETE RESTRICT ON UPDATE CASCADE
) ENGINE = InnoDB CHARACTER SET = utf8mb4 COLLATE = utf8mb4_general_ci COMMENT = 'CONSACTION (EURISCO in situ): conservation actions in place for the population, one row per code.' ROW_FORMAT = Dynamic;

-- 4. Descriptors

CREATE TABLE IF NOT EXISTS `mcpddescriptors` (
  `code` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL COMMENT 'Field code of the descriptor (e.g. SAMPSTAT). Primary id for this table.',
  `position` int NOT NULL COMMENT 'Order of the descriptors.',
  `scope` char(1) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL COMMENT 'Germplasm the descriptor applies to: B both, E ex-situ, I in-situ.',
  `value_type` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL COMMENT 'text, date (MCPD YYYYMMDD), country, decimal, dms, integer, code, institution, url or yesno.',
  `code_table` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NULL DEFAULT NULL COMMENT 'Table of the codes (id: code), for the coded descriptors.',
  `multiple` tinyint NOT NULL DEFAULT 0 COMMENT '1 when several values are allowed, separated by a semicolon without space.',
  `name_exsitu` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NULL DEFAULT NULL COMMENT 'Name for ex-situ germplasm (NULL: not an ex-situ descriptor).',
  `description_exsitu` text CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NULL COMMENT 'Description for ex-situ germplasm.',
  `name_insitu` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NULL DEFAULT NULL COMMENT 'Name for in-situ germplasm (NULL: not an in-situ descriptor).',
  `description_insitu` text CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NULL COMMENT 'Description for in-situ germplasm.',
  `standard` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NULL DEFAULT NULL COMMENT 'Standard the texts come from.',
  `created_on` datetime NULL DEFAULT CURRENT_TIMESTAMP COMMENT 'When the record was created.',
  `updated_on` timestamp NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT 'When the record was updated.',
  PRIMARY KEY (`code`) USING BTREE
) ENGINE = InnoDB CHARACTER SET = utf8mb4 COLLATE = utf8mb4_general_ci COMMENT = 'MCPD v2.1 and EURISCO descriptors of germplasm (ex-situ and in-situ): names and descriptions.' ROW_FORMAT = Dynamic;

INSERT IGNORE INTO `mcpddescriptors` (`code`, `position`, `scope`, `value_type`, `code_table`, `multiple`, `name_exsitu`, `description_exsitu`, `name_insitu`, `description_insitu`, `standard`) VALUES
  ('CONSERVATION', 1, 'B', 'code', 'conservation', 0, 'Conservation type', 'In-situ conservation means protecting and managing plant species directly within their natural habitats. Ex-situ conservation involves preserving plants outside their natural environments in artificial settings.', 'Conservation type', 'In-situ conservation means protecting and managing plant species directly within their natural habitats. Ex-situ conservation involves preserving plants outside their natural environments in artificial settings.', 'COUSIN'),
  ('NICODE', 2, 'B', 'country', NULL, 0, 'National Inventory code', 'Code identifying the National Inventory; the Three-letter ISO 3166-1 code of the country preparing the National Inventory. Exceptions are possible if agreed with EURISCO, such as NGB.', 'National Inventory code', 'Code identifying the National Inventory; the Three-letter ISO 3166-1 code of the country preparing the National Inventory. Exceptions are possible if agreed with EURISCO, such as NGB.', 'EURISCO'),
  ('PUID', 3, 'B', 'text', NULL, 0, 'Persistent unique identifier', 'Any persistent, unique identifier assigned to the accession so it can be unambiguously referenced at the global level and the information associated with it harvested through automated means.', 'Persistent unique identifier', 'Any persistent, unique identifier assigned to the accession so it can be unambiguously referenced at the global level and the information associated with it harvested through automated means. Report one PUID for each accession. This descriptor should be assigned only to those CWR populations that the National Focal Point considers as long-term available sources of germplasm (e.g. the population is being monitored and potentially available under the terms of the MLS).', 'MCPD v2.1; EURISCO in situ'),
  ('INSTCODE', 4, 'B', 'institution', NULL, 0, 'Institute code', 'FAO WIEWS code of the institute where the accession is maintained. The codes consist of the 3-letter ISO 3166 country code of the country where the institute is located plus a number (e.g., COL001).', 'Institute code', 'FAO WIEWS code of the institution responsible for, and/or organization that manages the CWR population (e.g. protected area authority, nature reserve manager, national park manager, private landowner, etc.). The codes consist of the Three-letter ISO 3166 country code of the country where the institute is located plus a number (e.g. COL001).', 'MCPD v2.1; EURISCO in situ'),
  ('INSTNAME', 5, 'I', 'text', NULL, 0, NULL, NULL, 'Institute name', 'Name and short address of the organization that manages the CWR population (e.g. protected area authority, nature reserve manager, national park manager, private landowner, etc.). This descriptor should be used only if INSTCODE has the value ''DUMMY'' because the FAO WIEWS code for this institute is not available.', 'EURISCO in situ'),
  ('ACCENUMB', 6, 'B', 'text', NULL, 0, 'Accession number', 'This is the unique identifier for accessions within a genebank, and is assigned when a sample is entered into the genebank collection (e.g., ‘PI 113869’).', 'Accession number', 'This is the unique identifier for CWR populations maintained in situ and is assigned by the organization managing the population.', 'MCPD v2.1; EURISCO in situ'),
  ('LIAISONCODE', 7, 'I', 'institution', NULL, 0, NULL, NULL, 'Liaison institute code', 'FAO WIEWS code of the institution that can liaise between the organization managing the CWR population and the interested user.', 'EURISCO in situ'),
  ('LIAISONNAME', 8, 'I', 'text', NULL, 0, NULL, NULL, 'Liaison institute name', 'Name, and brief address, of the institution that can liaise between the organization managing the CWR population and the interested user.', 'EURISCO in situ'),
  ('COLLNUMB', 9, 'E', 'text', NULL, 0, 'Collecting number', 'Original identifier assigned by the collector(s) of the sample, normally composed of the name or initials of the collector(s) followed by a number (e.g., ‘FM9909’).', NULL, NULL, 'MCPD v2.1'),
  ('COLLCODE', 10, 'E', 'institution', NULL, 0, 'Collecting institute code', 'FAO WIEWS code of the institute collecting the sample. If the holding institute has collected the material, the collecting institute code (COLLCODE) should be the same as the holding institute code (INSTCODE).', NULL, NULL, 'MCPD v2.1'),
  ('COLLNAME', 11, 'E', 'text', NULL, 0, 'Collecting institute name', 'Name of the institute collecting the sample. This descriptor should be used only if COLLCODE cannot be filled because the FAO WIEWS code for this institute is not available.', NULL, NULL, 'MCPD v2.1'),
  ('COLLINSTADDRESS', 12, 'E', 'text', NULL, 0, 'Collecting institute address', 'Address of the institute collecting the sample. This descriptor should be used only if COLLCODE cannot be filled since the FAO WIEWS code for this institute is not available.', NULL, NULL, 'MCPD v2.1'),
  ('COLLMISSID', 13, 'E', 'text', NULL, 0, 'Collecting mission identifier', 'Identifier of the collecting mission used by the Collecting Institute (4 or 4.1) (e.g., ‘CIATFOR-052’, ‘CN426’).', NULL, NULL, 'MCPD v2.1'),
  ('GENUS', 14, 'B', 'text', NULL, 0, 'Genus', 'Genus name for taxon. Initial uppercase letter required.', 'Genus', 'Genus name for taxon. Initial uppercase letter required.', 'MCPD v2.1'),
  ('SPECIES', 15, 'B', 'text', NULL, 0, 'Species', 'Specific epithet portion of the scientific name in lowercase letters. Only the following abbreviation is allowed: ‘sp.’', 'Species', 'Specific epithet portion of the scientific name in lowercase letters. Only the following abbreviation is allowed: ‘sp.’', 'MCPD v2.1'),
  ('SPAUTHOR', 16, 'B', 'text', NULL, 0, 'Species authority', 'Provide the authority for the species name.', 'Species authority', 'Provide the authority for the species name.', 'MCPD v2.1'),
  ('SUBTAXA', 17, 'B', 'text', NULL, 0, 'Subtaxon', 'Subtaxon can be used to store any additional taxonomic identifier. The following abbreviations are allowed: ‘subsp.’ (for subspecies); ‘convar.’ (for convariety); ‘var.’ (for variety); ‘f.’ (for form); ‘Group’ (for ‘cultivar group’).', 'Subtaxon', 'Subtaxon can be used to store any additional taxonomic identifier. The following abbreviations are allowed: ''subsp.'' (for subspecies); ''var.'' (for variety); ''f.'' (for form).', 'MCPD v2.1; EURISCO in situ'),
  ('SUBTAUTHOR', 18, 'B', 'text', NULL, 0, 'Subtaxon authority', 'Provide the subtaxon authority at the most detailed taxonomic level.', 'Subtaxon authority', 'Subtaxon authority at the most detailed taxonomic level.', 'MCPD v2.1; EURISCO in situ'),
  ('CROPNAME', 19, 'E', 'text', NULL, 0, 'Common crop name', 'Common name of the crop. Example: ''malting barley’, ’macadamia’, ‘maïs’.', NULL, NULL, 'MCPD v2.1'),
  ('ACCENAME', 20, 'B', 'text', NULL, 1, 'Accession name', 'Either a registered or other designation given to the material received, other than the donor’s accession number (23) or collecting number (3).', 'Population name', 'Designation given to the population observed.', 'MCPD v2.1; EURISCO in situ'),
  ('ACQDATE', 21, 'B', 'date', NULL, 0, 'Acquisition date', 'Date on which the accession entered the collection where YYYY is the year, MM is the month and DD is the day. Missing data (MM or DD) should be indicated with hyphens or ‘00’ [double zero].', 'Observation date', 'The most recent date the population was observed, where YYYY is the year, MM is the month and DD is the day. Missing data (MM or DD) should be indicated with hyphens or ''00'' [double zero].', 'MCPD v2.1; EURISCO in situ'),
  ('ORIGCTY', 22, 'B', 'country', NULL, 0, 'Country of origin', '3-letter ISO 3166-1 code of the country in which the sample was originally collected (e.g., landrace, crop wild relative, farmers’ variety), bred, or selected (e.g., breeding lines, GMOs, hybrids, etc.).', 'Country of occurrence', 'Three-letter ISO 3166-1 code of the country where the CWR population was observed or inventoried.', 'MCPD v2.1; EURISCO in situ'),
  ('COLLSITE', 23, 'B', 'text', NULL, 0, 'Location of collecting site', 'Location information below the country level that describes where the accession was collected, preferably in English.', 'Location of occurrence site', 'Location information below the country level where the population sample was observed. This might include the distance in km and direction from the nearest town, village or map grid reference point (e.g. 7km east of Wageningen in the province of Gelderland).', 'MCPD v2.1; EURISCO in situ'),
  ('DECLATITUDE', 24, 'B', 'decimal', NULL, 0, 'Latitude (Decimal degrees format)', 'Latitude expressed in decimal degrees. Positive values are North of the Equator; negative values are South of the Equator (e.g., -44.6975).', 'Latitude of occurrence site', 'Latitude expressed in decimal degrees. Positive values are north of the Equator; negative values are south of the Equator (e.g. -44.6975). The accuracy of this information that is going to be disseminated may be adjusted as considered appropriate by each country.', 'MCPD v2.1; EURISCO in situ'),
  ('LATITUDE', 25, 'E', 'dms', NULL, 0, 'Latitude (DMS format)', 'Degrees (2 digits), minutes (2 digits), and seconds (2 digits) followed by N (North) or S (South) (e.g., 103020S).', NULL, NULL, 'MCPD v2.1'),
  ('DECLONGITUDE', 26, 'B', 'decimal', NULL, 0, 'Longitude (Decimal degrees format)', 'Longitude expressed in decimal degrees. Positive values are East of the Greenwich Meridian; negative values are West of the Greenwich Meridian (e.g., +120.9123).', 'Longitude of occurrence site', 'Longitude expressed in decimal degrees. Positive values are east of the Greenwich Meridian; negative values are west of the Greenwich Meridian (e.g. +120.9123). The accuracy of this information that is going to be disseminated may be adjusted as considered appropriate by each country.', 'MCPD v2.1; EURISCO in situ'),
  ('LONGITUDE', 27, 'E', 'dms', NULL, 0, 'Longitude (DMS format)', 'Degrees (3 digits), minutes (2 digits), and seconds (2 digits) followed by E (East) or W (West) (e.g., 0762510W).', NULL, NULL, 'MCPD v2.1'),
  ('COORDUNCERT', 28, 'B', 'integer', NULL, 0, 'Coordinate uncertainty', 'Uncertainty associated with the coordinates in meters. Leave the value empty if the uncertainty is unknown.', 'Coordinate uncertainty [m]', 'Uncertainty associated with the coordinates in metres. Leave the value empty if the uncertainty is unknown. Can also be used to indicate the size of the distribution area of the CWR. The coordinate uncertainty should be adjusted if the accuracy of the geographic coordinates is reduced.', 'MCPD v2.1; EURISCO in situ'),
  ('COORDDATUM', 29, 'E', 'text', NULL, 0, 'Coordinate datum', 'The geodetic datum or spatial reference system upon which the coordinates given in decimal latitude and decimal longitude are based (e.g., WGS84, ETRS89, NAD83).', NULL, NULL, 'MCPD v2.1'),
  ('GEOREFMETH', 30, 'E', 'text', NULL, 0, 'Georeferencing method', 'The georeferencing method used (GPS, determined from map, gazetteer, or estimated using software).', NULL, NULL, 'MCPD v2.1'),
  ('ELEVATION', 31, 'B', 'decimal', NULL, 0, 'Elevation of collecting site', 'Elevation of collecting site expressed in meters above sea level. Negative values are allowed.', 'Elevation of site [masl]', 'Elevation of site expressed in metres above sea level. Negative values are allowed.', 'MCPD v2.1; EURISCO in situ'),
  ('COLLDATE', 32, 'E', 'date', NULL, 0, 'Collecting date', 'Collecting date of the sample, where YYYY is the year, MM is the month, and DD is the day.', NULL, NULL, 'MCPD v2.1'),
  ('BREDCODE', 33, 'E', 'institution', NULL, 0, 'Breeding institute code', 'FAO WIEWS code of the institute that has bred the material.', NULL, NULL, 'MCPD v2.1'),
  ('BREDNAME', 34, 'E', 'text', NULL, 0, 'Breeding institute name', 'Name of the institute (or person) that bred the material.', NULL, NULL, 'MCPD v2.1'),
  ('SAMPSTAT', 35, 'B', 'code', 'biologicalstatus', 0, 'Biological status', 'Biological status of the accession (e.g., wild, weedy, traditional cultivar/landrace, breeding material). The coding scheme proposed can be used at 3 different levels of detail: either by using the general codes (in boldface) such as 100, 200, 300, 400, or by using the more specific codes such as 110, 120, etc. 100) Wild 110) Natural 120) Semi-natural/wild 130) Semi-natural/sown 200) Weedy 300) Traditional cultivar/landrace 400) Breeding/research material 410) Breeder''s line 411) Synthetic population 412) Hybrid 413) Founder stock/base population 414) Inbred line (parent of hybrid cultivar) 415) Segregating population 416) Clonal selection 420) Genetic stock 421) Mutant (e.g. induced/insertion mutants, tilling populations) 422) Cytogenetic stocks (e.g. chromosome addition/substitution, aneuploids,amphiploids) 423) Other genetic stocks (e.g. mapping populations) 500) Advanced or improved cultivar (conventional breeding methods) 600) GMO (by genetic engineering) 999) Other (Elaborate in REMARKS field)', 'Biological status of accession', 'The coding scheme proposed can be used at two different levels of detail: either by using the general codes such as 100, 200, or by using the more specific codes such as 110, 120, etc. For in situ CWR populations: 100 Wild, 110 Natural, 120 Semi-natural/wild, 130 Semi-natural/sown, 200 Weedy, 999 Other (elaborate in REMARKS field).', 'MCPD v2.1; EURISCO in situ'),
  ('ANCEST', 36, 'E', 'text', NULL, 0, 'Ancestral data', 'Information about either pedigree or other description of ancestral information.', NULL, NULL, 'MCPD v2.1'),
  ('COLLSRC', 37, 'E', 'code', 'collectingsources', 0, 'Collecting/acquisition source', 'The source of the sample (e.g., wild habitat, farm, market). e coding scheme proposed can be used at 2 different levels of detail: either by using the general codes (in boldface) such as 10, 20, 30, 40, etc., or by using the more specific codes, such as 11, 12, etc. 10) Wild habitat 11) Forest or woodland 12) Shrubland 13) Grassland 14) Desert or tundra 15) Aquatic habitat 20) Farm or cultivated habitat 21) Field 22) Orchard 23) Backyard, kitchen or home garden (urban, peri-urban or rural) 24) Fallow land 25) Pasture 26) Farm store 27) Threshing floor 28) Park 30) Market or shop 40) Institute, Experimental station, Research organization, Genebank 50) Seed company 60) Weedy, disturbed or ruderal habitat 61) Roadside 62) Field margin 99) Other (Elaborate in REMARKS field)', NULL, NULL, 'MCPD v2.1'),
  ('DONORCODE', 38, 'E', 'institution', NULL, 0, 'Donor institute code', 'FAO WIEWS code of the donor institute.', NULL, NULL, 'MCPD v2.1'),
  ('DONORNAME', 39, 'E', 'text', NULL, 0, 'Donor institute name', 'Name of the donor institute (or person).', NULL, NULL, 'MCPD v2.1'),
  ('DONORNUMB', 40, 'E', 'text', NULL, 0, 'Donor accession number', 'Identifier assigned to an accession by the donor.', NULL, NULL, 'MCPD v2.1'),
  ('OTHERNUMB', 41, 'B', 'text', NULL, 1, 'Other identifiers', 'Any other identifiers known to exist in other collections for this accession.', 'Other identifiers associated with the accession', 'The identifier(s) of any sample of this population in an ex situ collection. Use the following format: INSTCODE:ACCENUMB;INSTCODE:identifier;... INSTCODE and identifier are separated by a colon without space. Pairs of INSTCODE and identifier are separated by a semicolon without space. When the institute is not known, the identifier should be preceded by a colon.', 'MCPD v2.1; EURISCO in situ'),
  ('DUPLSITE', 42, 'E', 'institution', NULL, 1, 'Location of safety duplicates', 'FAO WIEWS code of the institute(s) where a safety duplicate of the accession is maintained.', NULL, NULL, 'MCPD v2.1'),
  ('DUPLINSTNAME', 43, 'E', 'text', NULL, 1, 'Safety duplicate institute name', 'Name of the institute where a safety duplicate of the accession is maintained.', NULL, NULL, 'MCPD v2.1'),
  ('STORAGE', 44, 'B', 'code', 'storage', 1, 'Type of germplasm storage', 'If germplasm is maintained under different types of storage, multiple choices are allowed (e.g., seed, cryopreservation). 10) Seed collection 11) Short term 12) Medium term 13) Long term 20) Field collection 30) In vitro collection 40) Cryopreserved collection 50) DNA collection 99) Other (elaborate in REMARKS field)', 'Type of germplasm storage', 'For in situ CWR populations, this descriptor should always have the value 60 (in situ wild population).', 'MCPD v2.1; EURISCO in situ'),
  ('POPSRC', 45, 'I', 'code', 'populationsource', 1, NULL, NULL, 'Status of occurrence site', 'Habitat of the occurrence site of the population(s). The coding scheme can be applied either by using the general codes or the more specific codes. Multiple values are separated by a semicolon without space.', 'EURISCO in situ'),
  ('SITEPROT', 46, 'I', 'code', 'siteprotection', 1, NULL, NULL, 'Site protection', 'Indicate whether the site is protected under any legal or official protection. Multiple values are separated by a semicolon without space.', 'EURISCO in situ'),
  ('CONSACTION', 47, 'I', 'code', 'consaction', 1, NULL, NULL, 'Conservation actions in place', 'Indication whether conservation actions related to the population are in place. Use the IUCN classification scheme for conservation actions in place. Multiple values are separated by a semicolon without space.', 'EURISCO in situ'),
  ('MLSSTAT', 48, 'B', 'code', 'mlsstatus', 0, 'MLS status', 'The status of an accession with regards to the Multilateral System (MLS) of the International Treaty on Plant Genetic Resources for Food and Agriculture. Leave the value empty if the status is not known 0 No (not included) 1 Yes (included) 99 Other (elaborate in REMARKS field, e.g. ‘under development’)', 'MLS status of the accession', 'The status of the in situ accession of the CWR population with regards to the Multilateral System of Access and Benefit-Sharing (MLS) of the International Treaty, if available. 0: Not available under the MLS; 1: Available under the MLS.', 'MCPD v2.1; EURISCO in situ'),
  ('ACCEURL', 49, 'B', 'url', NULL, 0, 'Accession URL', 'URL linking to additional data about the accession.', 'Accession URL', 'URL linking to additional data about the population.', 'EURISCO'),
  ('AEGISSTAT', 50, 'E', 'yesno', NULL, 0, 'AEGIS status', 'Either if germplasm is registered or not on AEGIS (A European Genebank Integrated System). 0: No; 1: Yes.', NULL, NULL, 'EURISCO'),
  ('HISTORIC', 51, 'E', 'yesno', NULL, 0, 'Historic record', 'Indicates whether the record is historic, i.e. the accession is no longer maintained in the collection. 0: No; 1: Yes.', NULL, NULL, 'EURISCO'),
  ('REMARKS', 52, 'B', 'text', NULL, 1, 'Remarks', 'The remarks field is used to add notes or elaborate on descriptors with value 99 or 999 (e.g., COLLSRC:riverside).', 'Remarks', 'The remarks field is used to add notes or to elaborate on descriptors with value 99 or 999 (= Other). Prefix remarks with the field name they refer to and a colon (:) without space (e.g. COLLSRC:riverside). Distinct remarks referring to different fields are separated by semicolons without space.', 'MCPD v2.1; EURISCO in situ');

-- 5. Code descriptions of the EURISCO in situ standard

UPDATE `populationsource` SET `popsrc` = 'Other (elaborate in REMARKS field)' WHERE `id` = 99;
UPDATE `consaction` SET `consaction` = 'Other (elaborate in REMARKS field)' WHERE `id` = 99;
UPDATE `storage` SET `storage` = 'In situ wild population' WHERE `id` = 60;

-- 6. Values of the additional attributes

-- Their copy, kept
CREATE TABLE IF NOT EXISTS `cousin_attributedata_backup` (
  `id` int NOT NULL,
  `attribute_id` int NOT NULL,
  `attribute_name` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL,
  `foreign_id` int NOT NULL,
  `value` mediumtext CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NULL,
  `created_on` datetime NULL,
  `moved_on` datetime NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`) USING BTREE
) ENGINE = InnoDB CHARACTER SET = utf8mb4 COLLATE = utf8mb4_general_ci COMMENT = 'COUSIN: germplasm attribute values moved to mcpd columns (V4.26.12.08.200), kept as they were.' ROW_FORMAT = Dynamic;

INSERT IGNORE INTO `cousin_attributedata_backup` (`id`, `attribute_id`, `attribute_name`, `foreign_id`, `value`, `created_on`)
SELECT d.`id`, a.`id`, a.`name`, d.`foreign_id`, d.`value`, d.`created_on`
FROM `attributedata` d
       JOIN `attributes` a ON a.`id` = d.`attribute_id`
WHERE a.`target_table` = 'germinatebase'
  AND a.`name` IN ('NICODE', 'ACCEURL', 'AEGISSTAT', 'HISTORIC', 'INSTNAME', 'LIAISONCODE', 'LIAISONNAME', 'POPSRC', 'SITEPROT', 'CONSACTION');

-- A germplasm with such values but no mcpd record gets one
INSERT IGNORE INTO `mcpd` (`germinatebase_id`, `accenumb`)
SELECT DISTINCT g.`id`, g.`name`
FROM `cousin_attributedata_backup` b
       JOIN `germinatebase` g ON g.`id` = b.`foreign_id`
       LEFT JOIN `mcpd` m ON m.`germinatebase_id` = g.`id`
WHERE m.`germinatebase_id` IS NULL;

-- The latest value of each germplasm and attribute
DROP TEMPORARY TABLE IF EXISTS `cousin_latest`;
CREATE TEMPORARY TABLE `cousin_latest` AS
SELECT b.`attribute_name`, b.`foreign_id`, TRIM(b.`value`) AS `value`
FROM `cousin_attributedata_backup` b
       JOIN (SELECT `attribute_name`, `foreign_id`, MAX(`id`) AS `id` FROM `cousin_attributedata_backup` GROUP BY `attribute_name`, `foreign_id`) l ON l.`id` = b.`id`
WHERE NULLIF(TRIM(b.`value`), '') IS NOT NULL;

UPDATE `mcpd` m JOIN `cousin_latest` l ON l.`foreign_id` = m.`germinatebase_id` AND l.`attribute_name` = 'NICODE'
SET m.`nicode` = UPPER(l.`value`)
WHERE m.`nicode` IS NULL;

UPDATE `mcpd` m JOIN `cousin_latest` l ON l.`foreign_id` = m.`germinatebase_id` AND l.`attribute_name` = 'ACCEURL'
SET m.`acceurl` = l.`value`
WHERE m.`acceurl` IS NULL;

UPDATE `mcpd` m JOIN `cousin_latest` l ON l.`foreign_id` = m.`germinatebase_id` AND l.`attribute_name` = 'INSTNAME'
SET m.`instname` = l.`value`
WHERE m.`instname` IS NULL;

UPDATE `mcpd` m JOIN `cousin_latest` l ON l.`foreign_id` = m.`germinatebase_id` AND l.`attribute_name` = 'LIAISONCODE'
SET m.`liaisoncode` = UPPER(l.`value`)
WHERE m.`liaisoncode` IS NULL;

UPDATE `mcpd` m JOIN `cousin_latest` l ON l.`foreign_id` = m.`germinatebase_id` AND l.`attribute_name` = 'LIAISONNAME'
SET m.`liaisonname` = l.`value`
WHERE m.`liaisonname` IS NULL;

UPDATE `mcpd` m JOIN `cousin_latest` l ON l.`foreign_id` = m.`germinatebase_id` AND l.`attribute_name` = 'AEGISSTAT'
SET m.`aegisstat` = CASE WHEN LOWER(l.`value`) IN ('1', 'y', 'yes') THEN 1 WHEN LOWER(l.`value`) IN ('0', 'n', 'no') THEN 0 ELSE NULL END
WHERE m.`aegisstat` IS NULL;

UPDATE `mcpd` m JOIN `cousin_latest` l ON l.`foreign_id` = m.`germinatebase_id` AND l.`attribute_name` = 'HISTORIC'
SET m.`historic` = CASE WHEN LOWER(l.`value`) IN ('1', 'y', 'yes') THEN 1 WHEN LOWER(l.`value`) IN ('0', 'n', 'no') THEN 0 ELSE NULL END
WHERE m.`historic` IS NULL;

INSERT IGNORE INTO `mcpd_popsrc` (`germinatebase_id`, `code`)
SELECT l.`foreign_id`, c.`id`
FROM `cousin_latest` l
       JOIN JSON_TABLE(CONCAT('["', REPLACE(REPLACE(REPLACE(l.`value`, '\\', ''), '"', ''), ';', '","'), '"]'), '$[*]' COLUMNS (`part` varchar(32) PATH '$')) p
       JOIN `populationsource` c ON CAST(c.`id` AS CHAR) = TRIM(p.`part`)
WHERE l.`attribute_name` = 'POPSRC';

INSERT IGNORE INTO `mcpd_siteprot` (`germinatebase_id`, `code`)
SELECT l.`foreign_id`, c.`id`
FROM `cousin_latest` l
       JOIN JSON_TABLE(CONCAT('["', REPLACE(REPLACE(REPLACE(l.`value`, '\\', ''), '"', ''), ';', '","'), '"]'), '$[*]' COLUMNS (`part` varchar(32) PATH '$')) p
       JOIN `siteprotection` c ON CAST(c.`id` AS CHAR) = TRIM(p.`part`)
WHERE l.`attribute_name` = 'SITEPROT';

INSERT IGNORE INTO `mcpd_consaction` (`germinatebase_id`, `code`)
SELECT l.`foreign_id`, c.`id`
FROM `cousin_latest` l
       JOIN JSON_TABLE(CONCAT('["', REPLACE(REPLACE(REPLACE(l.`value`, '\\', ''), '"', ''), ';', '","'), '"]'), '$[*]' COLUMNS (`part` varchar(32) PATH '$')) p
       JOIN `consaction` c ON CAST(c.`id` AS CHAR) = TRIM(p.`part`)
WHERE l.`attribute_name` = 'CONSACTION';

DROP TEMPORARY TABLE IF EXISTS `cousin_latest`;

-- The attributes, now columns
DELETE d FROM `attributedata` d
  JOIN `attributes` a ON a.`id` = d.`attribute_id`
WHERE a.`target_table` = 'germinatebase'
  AND a.`name` IN ('NICODE', 'ACCEURL', 'AEGISSTAT', 'HISTORIC', 'INSTNAME', 'LIAISONCODE', 'LIAISONNAME', 'POPSRC', 'SITEPROT', 'CONSACTION');

DELETE a FROM `attributes` a
  LEFT JOIN `attributedata` d ON d.`attribute_id` = a.`id`
WHERE a.`target_table` = 'germinatebase'
  AND a.`name` IN ('NICODE', 'ACCEURL', 'AEGISSTAT', 'HISTORIC', 'INSTNAME', 'LIAISONCODE', 'LIAISONNAME', 'POPSRC', 'SITEPROT', 'CONSACTION')
  AND d.`id` IS NULL;
