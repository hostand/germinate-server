/*
 * COUSIN: the constraints of a climate (minimum, maximum, categories), as phenotypes.restrictions for a trait: the same
 * JSON ({"min": .., "max": .., "categories": [[..], ..]}). Filled by the climate import (CLIMATES sheet: "Min (only for
 * numeric climates)", "Max (only for numeric climates)", "Climate categories (comma separated)"), returned by the
 * climates table and the climates of the datasets (climateRestrictions).
 * Only when the column is not there yet (MySQL has no ADD COLUMN IF NOT EXISTS).
 * The version (4.26.11.27.200) is kept apart from the date versions of the official Germinate migrations.
 */
SET @column_exists = (SELECT COUNT(*) FROM `information_schema`.`COLUMNS`
                      WHERE `TABLE_SCHEMA` = DATABASE() AND `TABLE_NAME` = 'climates' AND `COLUMN_NAME` = 'restrictions');
SET @statement = IF(@column_exists = 0,
                    'ALTER TABLE `climates` ADD COLUMN `restrictions` json NULL COMMENT ''The constraints of the climate (min, max, categories), as phenotypes.restrictions.'' AFTER `datatype`',
                    'SELECT 1');
PREPARE add_column FROM @statement;
EXECUTE add_column;
DEALLOCATE PREPARE add_column;
