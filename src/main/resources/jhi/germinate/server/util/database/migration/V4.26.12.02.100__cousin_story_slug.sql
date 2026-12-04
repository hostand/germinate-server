/*
 * COUSIN: data stories get a slug, the short name of their link (#/story/<slug>).
 *
 * 1. `stories`.`slug`: optional, unique, lower case letters, digits and hyphens (checked by the server).
 * 2. The stories already there get one made from their name (lower case, any other characters become hyphens); one
 *    already taken gets "-<id>" added. The curators can change it in the form of the story.
 *
 * The view `view_table_stories` (story_slug) is recreated at every start from init/views_procedures.sql.
 * Story steps need nothing: a step without page details (pageConfig.pageDetails) is replayed by its route, as before.
 * The version (4.26.12.02.100) is kept apart from the date versions of the official Germinate migrations.
 */

ALTER TABLE `stories`
  ADD COLUMN `slug` varchar(100) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NULL DEFAULT NULL AFTER `name`;

UPDATE `stories`
SET `slug` = LEFT(TRIM(BOTH '-' FROM REGEXP_REPLACE(LOWER(`name`), '[^a-z0-9]+', '-')), 90)
WHERE `slug` IS NULL;

UPDATE `stories` SET `slug` = CONCAT('story-', `id`) WHERE `slug` IS NULL OR `slug` = '';

/* Same slug as an older story: "-<id>" added (a self join through a derived table, which MySQL allows in an UPDATE) */
UPDATE `stories` s
  JOIN (SELECT `id`, `slug`, ROW_NUMBER() OVER (PARTITION BY `slug` ORDER BY `id`) AS `n` FROM `stories`) d ON d.`id` = s.`id`
SET s.`slug` = CONCAT(d.`slug`, '-', s.`id`)
WHERE d.`n` > 1;

/* Unique once the slugs of the stories already there are */
ALTER TABLE `stories` ADD UNIQUE INDEX `stories_slug` (`slug`);
