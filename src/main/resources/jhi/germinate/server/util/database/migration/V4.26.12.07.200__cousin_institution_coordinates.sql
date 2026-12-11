/*
 * COUSIN: the coordinates of an institution (WGS84 decimal degrees), filled from FAO WIEWS with its other data (see
 * CousinWiewsInstitutions) and returned by the institution tables (institutionLatitude, institutionLongitude), whose
 * rows then show the institution on a map. Only when the columns are not there yet (MySQL has no ADD COLUMN IF NOT
 * EXISTS). The partner institutions of the presets (V4.26.12.07.100) get the coordinates of their location.
 */
SET @column_exists = (SELECT COUNT(*) FROM `information_schema`.`COLUMNS`
                      WHERE `TABLE_SCHEMA` = DATABASE() AND `TABLE_NAME` = 'institutions' AND `COLUMN_NAME` = 'latitude');
SET @statement = IF(@column_exists = 0,
                    'ALTER TABLE `institutions` ADD COLUMN `latitude` decimal(64, 10) NULL DEFAULT NULL COMMENT ''Latitude of the institution (WGS84).'' AFTER `address`, ADD COLUMN `longitude` decimal(64, 10) NULL DEFAULT NULL COMMENT ''Longitude of the institution (WGS84).'' AFTER `latitude`',
                    'SELECT 1');
PREPARE add_columns FROM @statement;
EXECUTE add_columns;
DEALLOCATE PREPARE add_columns;

-- The partner institutions: the coordinates of the location of the same name (location type "datasets", in the group
-- "Project partners")
UPDATE `institutions` i
  JOIN `locations` l ON l.`site_name` = i.`name`
  JOIN `groupmembers` gm ON gm.`foreign_id` = l.`id`
  JOIN `groups` g ON g.`id` = gm.`group_id` AND g.`name` = 'Project partners'
  JOIN `grouptypes` gt ON gt.`id` = g.`grouptype_id` AND gt.`target_table` = 'locations'
SET i.`latitude`  = l.`latitude`,
    i.`longitude` = l.`longitude`
WHERE i.`latitude` IS NULL
  AND l.`latitude` IS NOT NULL
  AND l.`longitude` IS NOT NULL;
