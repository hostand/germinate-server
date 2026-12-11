/*
 * COUSIN: historic country codes (ISO 3166-3, as listed on https://en.wikipedia.org/wiki/ISO_3166-3), a FALLBACK only:
 * when a country code (alpha-3) is referenced (Genesys country of origin, the country of an institute code, ...) and is
 * not in `countries`, its name and flag are looked up here. `countries` is never changed and nothing links to these
 * tables: a code already in `countries` (the former ATF of the French Southern and Antarctic Territories is the current
 * ATF of the French Southern Territories) is not added.
 *
 * Flag: `flag` (a historic flag of the web app, assets/img/flags-historic: divided countries and Yugoslavia, renamed to
 * the historic Serbia and Montenegro), else the flag of the single successor (renamed, merged).
 * Safe to run again.
 */

CREATE TABLE IF NOT EXISTS `historiccountries` (
  `id` int NOT NULL AUTO_INCREMENT COMMENT 'Primary id for this table.',
  `country_code3` char(3) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL COMMENT 'Former ISO 3166-1 alpha-3 code.',
  `country_code2` char(2) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL COMMENT 'Former ISO 3166-1 alpha-2 code (some are used again by other countries: never used for a flag).',
  `country_code4` char(4) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL COMMENT 'ISO 3166-3 code.',
  `country_numeric` char(3) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NULL DEFAULT NULL COMMENT 'Former ISO 3166-1 numeric code.',
  `country_name` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL COMMENT 'Former country name.',
  `valid_from` smallint NULL DEFAULT NULL COMMENT 'First year of validity of the code.',
  `valid_to` smallint NULL DEFAULT NULL COMMENT 'Last year of validity of the code.',
  `change_type` enum('renamed','merged','divided') CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL COMMENT 'What became of the country.',
  `flag` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NULL DEFAULT NULL COMMENT 'Historic flag of the web app (assets/img/flags-historic/<flag>.svg); NULL: the flag of the single successor, else none.',
  `created_on` datetime NULL DEFAULT CURRENT_TIMESTAMP COMMENT 'When the record was created.',
  `updated_on` timestamp NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT 'When the record was updated.',
  PRIMARY KEY (`id`) USING BTREE,
  UNIQUE INDEX `historiccountries_code3` (`country_code3`) USING BTREE,
  UNIQUE INDEX `historiccountries_code4` (`country_code4`) USING BTREE
) ENGINE = InnoDB CHARACTER SET = utf8mb4 COLLATE = utf8mb4_general_ci COMMENT = 'COUSIN: historic country codes (ISO 3166-3), a fallback for codes not in countries (name and flag only).' ROW_FORMAT = Dynamic;

CREATE TABLE IF NOT EXISTS `historiccountrysuccessors` (
  `id` int NOT NULL AUTO_INCREMENT COMMENT 'Primary id for this table.',
  `historiccountry_id` int NOT NULL COMMENT 'Foreign key to historiccountries.id.',
  `country_code3` char(3) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL COMMENT 'Alpha-3 code of the successor: in countries, or historic (Yugoslavia -> Serbia and Montenegro).',
  `position` smallint NOT NULL DEFAULT 0 COMMENT 'Order of the successors (as ISO 3166-3 lists them).',
  `created_on` datetime NULL DEFAULT CURRENT_TIMESTAMP COMMENT 'When the record was created.',
  `updated_on` timestamp NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT 'When the record was updated.',
  PRIMARY KEY (`id`) USING BTREE,
  UNIQUE INDEX `historiccountrysuccessors_unique` (`historiccountry_id`, `country_code3`) USING BTREE,
  CONSTRAINT `historiccountrysuccessors_country_fk` FOREIGN KEY (`historiccountry_id`) REFERENCES `historiccountries` (`id`) ON DELETE CASCADE ON UPDATE CASCADE
) ENGINE = InnoDB CHARACTER SET = utf8mb4 COLLATE = utf8mb4_general_ci COMMENT = 'COUSIN: the countries a historic country code became (ISO 3166-3).' ROW_FORMAT = Dynamic;

-- The codes, those already in countries left out

DROP TEMPORARY TABLE IF EXISTS `cousin_historic_load`;
CREATE TEMPORARY TABLE `cousin_historic_load` (
  `code3` char(3), `code2` char(2), `code4` char(4), `num` char(3), `name` varchar(255), `vfrom` smallint, `vto` smallint, `kind` varchar(10), `flag` varchar(32), `successors` varchar(255)
) CHARACTER SET = utf8mb4 COLLATE = utf8mb4_general_ci;

INSERT INTO `cousin_historic_load` VALUES
  ('ATB', 'BQ', 'BQAQ', NULL,  'British Antarctic Territory', 1974, 1979, 'merged', NULL, 'ATA'),
  ('BUR', 'BU', 'BUMM', '104', 'Burma', 1974, 1989, 'renamed', NULL, 'MMR'),
  ('BYS', 'BY', 'BYAA', '112', 'Byelorussian SSR', 1974, 1992, 'renamed', NULL, 'BLR'),
  ('CTE', 'CT', 'CTKI', '128', 'Canton and Enderbury Islands', 1974, 1984, 'merged', NULL, 'KIR'),
  ('CSK', 'CS', 'CSHH', '200', 'Czechoslovakia', 1974, 1993, 'divided', 'csk', 'CZE,SVK'),
  ('DHY', 'DY', 'DYBJ', '204', 'Dahomey', 1974, 1977, 'renamed', NULL, 'BEN'),
  ('ATN', 'NQ', 'NQAQ', '216', 'Dronning Maud Land', 1974, 1983, 'merged', NULL, 'ATA'),
  ('TMP', 'TP', 'TPTL', '626', 'East Timor', 1974, 2002, 'renamed', NULL, 'TLS'),
  ('FXX', 'FX', 'FXFR', '249', 'France, Metropolitan', 1993, 1997, 'merged', NULL, 'FRA'),
  ('AFI', 'AI', 'AIDJ', '262', 'French Afars and Issas', 1974, 1977, 'renamed', NULL, 'DJI'),
  ('ATF', 'FQ', 'FQHH', NULL,  'French Southern and Antarctic Territories', 1974, 1979, 'divided', NULL, 'ATA,ATF'),
  ('DDR', 'DD', 'DDDE', '278', 'German Democratic Republic', 1974, 1990, 'merged', NULL, 'DEU'),
  ('GEL', 'GE', 'GEHH', NULL,  'Gilbert Islands', 1974, 1979, 'renamed', NULL, 'KIR'),
  ('JTN', 'JT', 'JTUM', '396', 'Johnston Island', 1974, 1986, 'merged', NULL, 'UMI'),
  ('MID', 'MI', 'MIUM', '488', 'Midway Islands', 1974, 1986, 'merged', NULL, 'UMI'),
  ('ANT', 'AN', 'ANHH', '530', 'Netherlands Antilles', 1974, 2010, 'divided', 'ant', 'BES,CUW,SXM'),
  ('NTZ', 'NT', 'NTHH', '536', 'Neutral Zone', 1974, 1993, 'divided', NULL, 'IRQ,SAU'),
  ('NHB', 'NH', 'NHVU', NULL,  'New Hebrides', 1974, 1980, 'renamed', NULL, 'VUT'),
  ('PCI', 'PC', 'PCHH', '582', 'Pacific Islands (Trust Territory)', 1974, 1986, 'divided', 'pci', 'MHL,FSM,MNP,PLW'),
  ('PCZ', 'PZ', 'PZPA', NULL,  'Panama Canal Zone', 1974, 1980, 'merged', NULL, 'PAN'),
  ('SCG', 'CS', 'CSXX', '891', 'Serbia and Montenegro', 2003, 2006, 'divided', 'scg', 'MNE,SRB'),
  ('SKM', 'SK', 'SKIN', NULL,  'Sikkim', 1974, 1975, 'merged', NULL, 'IND'),
  ('RHO', 'RH', 'RHZW', NULL,  'Southern Rhodesia', 1974, 1980, 'renamed', NULL, 'ZWE'),
  ('PUS', 'PU', 'PUUM', '849', 'United States Miscellaneous Pacific Islands', 1974, 1986, 'merged', NULL, 'UMI'),
  ('HVO', 'HV', 'HVBF', '854', 'Upper Volta', 1974, 1984, 'renamed', NULL, 'BFA'),
  ('SUN', 'SU', 'SUHH', '810', 'USSR', 1974, 1992, 'divided', 'sun', 'ARM,AZE,EST,GEO,KAZ,KGZ,LVA,LTU,MDA,RUS,TJK,TKM,UZB'),
  ('VDR', 'VD', 'VDVN', NULL,  'Viet-Nam, Democratic Republic of', 1974, 1977, 'merged', NULL, 'VNM'),
  ('WAK', 'WK', 'WKUM', '872', 'Wake Island', 1974, 1986, 'merged', NULL, 'UMI'),
  ('YMD', 'YD', 'YDYE', '720', 'Yemen, Democratic', 1974, 1990, 'merged', NULL, 'YEM'),
  ('YUG', 'YU', 'YUCS', '891', 'Yugoslavia', 1974, 2003, 'renamed', 'scg', 'SCG'),
  ('ZAR', 'ZR', 'ZRCD', '180', 'Zaire', 1974, 1997, 'renamed', NULL, 'COD');

INSERT IGNORE INTO `historiccountries` (`country_code3`, `country_code2`, `country_code4`, `country_numeric`, `country_name`, `valid_from`, `valid_to`, `change_type`, `flag`)
SELECT `l`.`code3`, `l`.`code2`, `l`.`code4`, `l`.`num`, `l`.`name`, `l`.`vfrom`, `l`.`vto`, `l`.`kind`, `l`.`flag`
FROM `cousin_historic_load` AS `l`
WHERE NOT EXISTS (SELECT 1 FROM `countries` AS `c` WHERE `c`.`country_code3` = `l`.`code3`);

-- The successors: one row per code of the list, in its order (up to 13)
INSERT IGNORE INTO `historiccountrysuccessors` (`historiccountry_id`, `country_code3`, `position`)
SELECT `h`.`id`, TRIM(SUBSTRING_INDEX(SUBSTRING_INDEX(`l`.`successors`, ',', `n`.`n`), ',', -1)), `n`.`n`
FROM `cousin_historic_load` AS `l`
  JOIN `historiccountries` AS `h` ON `h`.`country_code3` = `l`.`code3`
  JOIN (SELECT 1 AS `n` UNION ALL SELECT 2 UNION ALL SELECT 3 UNION ALL SELECT 4 UNION ALL SELECT 5 UNION ALL SELECT 6 UNION ALL SELECT 7
        UNION ALL SELECT 8 UNION ALL SELECT 9 UNION ALL SELECT 10 UNION ALL SELECT 11 UNION ALL SELECT 12 UNION ALL SELECT 13) AS `n`
    ON `n`.`n` <= 1 + LENGTH(`l`.`successors`) - LENGTH(REPLACE(`l`.`successors`, ',', ''));

DROP TEMPORARY TABLE IF EXISTS `cousin_historic_load`;
