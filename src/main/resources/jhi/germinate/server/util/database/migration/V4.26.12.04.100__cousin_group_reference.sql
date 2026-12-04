/*
 * COUSIN: reference groups. Only they can be shown among the featured groups of the home page (as reference images
 * are the ones shown for an item).
 *
 * 1. `groups`.`is_reference`: set by the data curators (PATCH group/{id}/reference), not by the group form.
 * 2. The groups already shown on the home page are those with a group image (their icon): they become reference groups,
 *    so the home page looks as before.
 *
 * The view `view_table_groups` (group_is_reference) is recreated at every start from init/views_procedures.sql.
 * The version (4.26.12.04.100) is kept apart from the date versions of the official Germinate migrations.
 */

ALTER TABLE `groups`
  ADD COLUMN `is_reference` tinyint(1) NOT NULL DEFAULT 0 AFTER `visibility`;

UPDATE `groups` g
SET g.`is_reference` = 1
WHERE EXISTS (SELECT 1 FROM `images` i JOIN `imagetypes` t ON t.`id` = i.`imagetype_id`
              WHERE t.`reference_table` = 'groups' AND i.`foreign_id` = g.`id`);
