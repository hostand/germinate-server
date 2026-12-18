/*
 * COUSIN: the germplasm whose passport was improved with the data of Genesys when edited (not those imported from
 * Genesys). Both have the GENESYS_* attributes; only those here can be updated from Genesys again. Removed with its
 * germplasm.
 */
CREATE TABLE IF NOT EXISTS `cousin_genesys_updates` (
  `germinatebase_id` int NOT NULL COMMENT 'The germplasm (germinatebase.id).',
  `created_on` datetime NULL DEFAULT CURRENT_TIMESTAMP COMMENT 'The first time.',
  `updated_on` timestamp NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT 'The last time.',
  PRIMARY KEY (`germinatebase_id`) USING BTREE,
  CONSTRAINT `cousin_genesys_updates_ibfk_germinatebase` FOREIGN KEY (`germinatebase_id`) REFERENCES `germinatebase` (`id`) ON DELETE CASCADE ON UPDATE CASCADE
) ENGINE = InnoDB CHARACTER SET = utf8mb4 COLLATE = utf8mb4_general_ci ROW_FORMAT = DYNAMIC;
