/*
 * COUSIN: data resources (fileresources) with the states of the datasets (datasetstates: public, private, hidden) and
 * permissions of their own, as the datasets:
 * - public: everybody;
 * - private: administrators, and the users and user groups given a permission on the resource (fileresourcepermissions);
 * - hidden: only its creator (fileresources.created_by) and administrators; permissions do not apply.
 * The resources there already are public. The view view_table_fileresources (views_procedures.sql, made again at every
 * start) gives the state (fileresource_state) and the creator (fileresource_created_by).
 */
SET @column_exists = (SELECT COUNT(*) FROM `information_schema`.`COLUMNS`
                      WHERE `TABLE_SCHEMA` = DATABASE() AND `TABLE_NAME` = 'fileresources' AND `COLUMN_NAME` = 'fileresourcestate_id');
SET @statement = IF(@column_exists = 0,
                    'ALTER TABLE `fileresources` ADD COLUMN `fileresourcestate_id` int NOT NULL DEFAULT 1 COMMENT ''Foreign key to datasetstates: public, private or hidden (as the datasets).'' AFTER `project_id`, ADD COLUMN `created_by` int NULL DEFAULT NULL COMMENT ''The user (Gatekeeper id) who created the resource: the only one, with the administrators, seeing it when hidden.'' AFTER `fileresourcestate_id`, ADD INDEX `fileresourcestate_id` (`fileresourcestate_id`), ADD CONSTRAINT `fileresources_ibfk_3` FOREIGN KEY (`fileresourcestate_id`) REFERENCES `datasetstates` (`id`) ON DELETE RESTRICT ON UPDATE CASCADE',
                    'SELECT 1');
PREPARE add_columns FROM @statement;
EXECUTE add_columns;
DEALLOCATE PREPARE add_columns;

-- The resources there already are public
UPDATE `fileresources` SET `fileresourcestate_id` = 1 WHERE `fileresourcestate_id` IS NULL OR `fileresourcestate_id` NOT IN (SELECT `id` FROM `datasetstates`);

CREATE TABLE IF NOT EXISTS `fileresourcepermissions`  (
  `id` int NOT NULL AUTO_INCREMENT COMMENT 'Primary id for this table. This uniquely identifies the row.',
  `fileresource_id` int NOT NULL COMMENT 'Foreign key to fileresources (fileresources.id).',
  `user_id` int NULL DEFAULT NULL COMMENT 'Foreign key to Gatekeeper users (Gatekeeper users id).',
  `group_id` int NULL DEFAULT NULL COMMENT 'Foreign key to usergroups table.',
  `created_on` datetime NULL DEFAULT CURRENT_TIMESTAMP COMMENT 'When the record was created.',
  `updated_on` timestamp NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT 'When the record was updated.',
  PRIMARY KEY (`id`) USING BTREE,
  INDEX `fileresource_id`(`fileresource_id`) USING BTREE,
  INDEX `user_id`(`user_id`) USING BTREE,
  INDEX `group_id`(`group_id`) USING BTREE,
  CONSTRAINT `fileresourcepermissions_ibfk_1` FOREIGN KEY (`fileresource_id`) REFERENCES `fileresources` (`id`) ON DELETE CASCADE ON UPDATE CASCADE,
  CONSTRAINT `fileresourcepermissions_ibfk_2` FOREIGN KEY (`group_id`) REFERENCES `usergroups` (`id`) ON DELETE CASCADE ON UPDATE CASCADE
) ENGINE = InnoDB CHARACTER SET = utf8mb4 COLLATE = utf8mb4_general_ci COMMENT = 'COUSIN: which users and user groups can see which private data resources (as datasetpermissions).' ROW_FORMAT = Dynamic;
