/*
 * COUSIN: the permissions of the datasets created by an import that are not public (private, hidden).
 * - data_import_jobs.cousin_usergroup_ids: the user groups given with the import (JSON array of ids), given the
 *   permission on its datasets as well.
 * - data_import_jobs.cousin_dataset_id_before: the highest dataset id when the import started (the datasets created by the
 *   import are those after it, in the state of the import).
 * Once the import is done (DatasetImportJobCheckerTask), the user who imported and those groups get the permission on
 * these datasets. Before: nobody but the administrators saw a private dataset just imported, not even its importer.
 * The descriptions of the dataset states say how they work now.
 * Only when the columns are not there yet (MySQL has no ADD COLUMN IF NOT EXISTS).
 */
SET @column_exists = (SELECT COUNT(*) FROM `information_schema`.`COLUMNS`
                      WHERE `TABLE_SCHEMA` = DATABASE() AND `TABLE_NAME` = 'data_import_jobs' AND `COLUMN_NAME` = 'cousin_usergroup_ids');
SET @statement = IF(@column_exists = 0,
                    'ALTER TABLE `data_import_jobs` ADD COLUMN `cousin_usergroup_ids` json NULL COMMENT ''COUSIN: the user groups given the permission on the datasets created by the import (not public).''',
                    'SELECT 1');
PREPARE add_column FROM @statement;
EXECUTE add_column;
DEALLOCATE PREPARE add_column;

SET @column_exists = (SELECT COUNT(*) FROM `information_schema`.`COLUMNS`
                      WHERE `TABLE_SCHEMA` = DATABASE() AND `TABLE_NAME` = 'data_import_jobs' AND `COLUMN_NAME` = 'cousin_dataset_id_before');
SET @statement = IF(@column_exists = 0,
                    'ALTER TABLE `data_import_jobs` ADD COLUMN `cousin_dataset_id_before` int NULL COMMENT ''COUSIN: the highest dataset id when the import started (its datasets are those after it).''',
                    'SELECT 1');
PREPARE add_column FROM @statement;
EXECUTE add_column;
DEALLOCATE PREPARE add_column;

-- What the states do (the code: DatasetTableResource.getDatasetsForUser; the import: DatasetImportJobCheckerTask)
UPDATE `datasetstates` SET `description` = 'Public datasets are visible to everybody (all users, and everybody on public web interfaces).' WHERE `name` = 'public';
UPDATE `datasetstates` SET `description` = 'Private datasets are visible to administrators and to the users and user groups given a permission on them. Imported as private, the importing user (and the user groups chosen with the import) get the permission automatically.' WHERE `name` = 'private';
UPDATE `datasetstates` SET `description` = 'Hidden datasets work as private ones: visible to administrators and to the users and user groups given a permission on them (the importing user and the chosen groups included).' WHERE `name` = 'hidden';
