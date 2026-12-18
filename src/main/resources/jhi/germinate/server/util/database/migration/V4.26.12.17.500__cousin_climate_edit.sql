/*
 * COUSIN: the climates created, changed and merged on their page, as the traits (CousinVariableEdit).
 *
 * 1. Their short names in capitals, without spaces (as V4.26.12.17.400 for the traits): left as it is when it would
 *    become the same as that of another climate.
 * 2. Synonyms of climates: the names of those merged into another one.
 */

UPDATE `climates` `c`
JOIN (
  SELECT UPPER(REGEXP_REPLACE(`short_name`, '[[:space:]]+', '')) AS `target`
  FROM `climates`
  WHERE `short_name` IS NOT NULL
  GROUP BY `target`
  HAVING COUNT(DISTINCT `short_name`) = 1
) `t` ON `t`.`target` = UPPER(REGEXP_REPLACE(`c`.`short_name`, '[[:space:]]+', ''))
SET `c`.`short_name` = `t`.`target`
WHERE BINARY `c`.`short_name` <> BINARY `t`.`target`;

INSERT INTO `synonymtypes` (`target_table`, `name`, `description`)
SELECT 'climates', 'Climates', 'Climate synonyms'
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `synonymtypes` WHERE `target_table` = 'climates');
