/*
 * COUSIN: the embargo of an internal dataset (CousinDatasetEmbargo): hidden (its creator and administrators only)
 * before embargo_start and after the day embargo_end; the state chosen (dataset_state_id) in between. Without dates
 * nothing changes. date_start and date_end stay the period of the data (Content start date, Content end date).
 * The view view_table_datasets (views_procedures.sql, made again at every start) gives the state in force
 * (dataset_state), the state chosen (dataset_state_stored) and the dates.
 */
SET @column_exists = (SELECT COUNT(*) FROM `information_schema`.`COLUMNS`
                      WHERE `TABLE_SCHEMA` = DATABASE() AND `TABLE_NAME` = 'datasets' AND `COLUMN_NAME` = 'embargo_start');
SET @statement = IF(@column_exists = 0,
                    'ALTER TABLE `datasets` ADD COLUMN `embargo_start` date NULL DEFAULT NULL COMMENT ''COUSIN: internal datasets are hidden before this day.'' AFTER `date_end`, ADD COLUMN `embargo_end` date NULL DEFAULT NULL COMMENT ''COUSIN: internal datasets are hidden after this day.'' AFTER `embargo_start`',
                    'SELECT 1');
PREPARE add_columns FROM @statement;
EXECUTE add_columns;
DEALLOCATE PREPARE add_columns;
