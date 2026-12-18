/*
 * COUSIN: the short name of a trait is in capitals, without spaces (CousinVariableEdit does it for the new ones).
 *
 * The existing ones are brought to this form. Left as it is: a short name that would become the same as that of another
 * trait (such as "PL HT" when there is "PLHT"), a person has to decide. Differences of capitals only never do that: the
 * comparison of the column ignores them already.
 */

UPDATE `phenotypes` `p`
JOIN (
  SELECT UPPER(REGEXP_REPLACE(`short_name`, '[[:space:]]+', '')) AS `target`
  FROM `phenotypes`
  WHERE `short_name` IS NOT NULL
  GROUP BY `target`
  HAVING COUNT(DISTINCT `short_name`) = 1
) `t` ON `t`.`target` = UPPER(REGEXP_REPLACE(`p`.`short_name`, '[[:space:]]+', ''))
SET `p`.`short_name` = `t`.`target`
WHERE BINARY `p`.`short_name` <> BINARY `t`.`target`;
