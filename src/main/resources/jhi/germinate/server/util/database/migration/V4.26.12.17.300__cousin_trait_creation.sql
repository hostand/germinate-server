/*
 * COUSIN: traits and climates created on the page.
 *
 * 1. phenotypes.short_name: 23 characters, 20 for the user and 3 for the _OD of the observation date trait, which is
 *    created with every trait that is not a date (CousinVariableEdit). The climates keep 20: their values have a date.
 * 2. created_by: the user who created the trait or climate (a user of Gatekeeper, no foreign key, as datasets). A data
 *    curator changes and deletes only their own. Empty for the existing ones: administrators only.
 * 3. The units of the numbers without a physical unit: a trait of type numeric needs a unit on the page.
 */

ALTER TABLE `phenotypes`
  MODIFY COLUMN `short_name` char(23) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL COMMENT 'Shortened name for the phenotype. This is used in table columns where space is an issue.',
  ADD COLUMN `created_by` int DEFAULT NULL COMMENT 'COUSIN: the user who created the trait (Gatekeeper). NULL when not known, such as imported traits.';

ALTER TABLE `climates`
  ADD COLUMN `created_by` int DEFAULT NULL COMMENT 'COUSIN: the user who created the climate (Gatekeeper). NULL when not known, such as imported climates.';

INSERT INTO `units` (`unit_name`, `unit_abbreviation`, `unit_description`)
SELECT 'count', 'count', 'Number of items, such as spikes per plant or seeds per spike'
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `units` WHERE `unit_name` = 'count' OR BINARY `unit_abbreviation` = BINARY 'count');

INSERT INTO `units` (`unit_name`, `unit_abbreviation`, `unit_description`)
SELECT 'score', 'score', 'Position on a rating scale, such as a disease score'
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `units` WHERE `unit_name` = 'score' OR BINARY `unit_abbreviation` = BINARY 'score');
