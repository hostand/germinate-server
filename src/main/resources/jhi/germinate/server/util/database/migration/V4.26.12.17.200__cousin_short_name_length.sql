/*
 * COUSIN: the short name of the traits and climates: 20 characters instead of 10. The observation date of a trait has
 * its short name followed by _OD, which left 7 characters for the name itself.
 */

ALTER TABLE `phenotypes`
  MODIFY COLUMN `short_name` char(20) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL COMMENT 'Shortened name for the phenotype. This is used in table columns where space is an issue.';

ALTER TABLE `climates`
  MODIFY COLUMN `short_name` char(20) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL COMMENT 'Shortened version of the climate name which is used in some table headers.';
