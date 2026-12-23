-- COUSIN: the germplasm list of a trials template (2026-12-21). Where it came from (germplasm_source: all, marked,
-- group, dataset; the group or dataset and its name when it was saved) and, but for all, the germplasm themselves as
-- they were when the list was saved (templategermplasm). A trials template is saved only with its list (the code).
ALTER TABLE `templates`
  ADD COLUMN `germplasm_source` varchar(16) NULL AFTER `has_elevation`,
  ADD COLUMN `germplasm_source_id` int NULL AFTER `germplasm_source`,
  ADD COLUMN `germplasm_source_name` varchar(255) NULL AFTER `germplasm_source_id`;

CREATE TABLE IF NOT EXISTS `templategermplasm`  (
  `id` int NOT NULL AUTO_INCREMENT,
  `template_id` int NOT NULL,
  `germinatebase_id` int NOT NULL,
  PRIMARY KEY (`id`) USING BTREE,
  UNIQUE INDEX `templategermplasm_unique`(`template_id`, `germinatebase_id`) USING BTREE,
  INDEX `templategermplasm_germinatebase_id`(`germinatebase_id`) USING BTREE,
  CONSTRAINT `templategermplasm_ibfk_1` FOREIGN KEY (`template_id`) REFERENCES `templates` (`id`) ON DELETE CASCADE ON UPDATE CASCADE,
  CONSTRAINT `templategermplasm_ibfk_2` FOREIGN KEY (`germinatebase_id`) REFERENCES `germinatebase` (`id`) ON DELETE CASCADE ON UPDATE CASCADE
) ENGINE = InnoDB CHARACTER SET = utf8mb4 COLLATE = utf8mb4_general_ci COMMENT = 'COUSIN: the germplasm list of a trials template.' ROW_FORMAT = Dynamic;
