/*
 * COUSIN: the images of the data stories (type "storysteps": the cover of a story, the image of a step) already there
 * get what new ones get when they are added (StoryIndividualResource):
 *
 * 1. Their description: that of their step (a step image) or of their story (a cover), only when it is still the name
 *    of their file (the one given by upstream Germinate; a description written by hand stays).
 * 2. The tags of their story (stories.tags), each found by its name among the image tags (case ignored) or created; the
 *    tags an image already has stay.
 *
 * Their name in the Images page is that of their step or story (view_table_images, init/views_procedures.sql).
 * Literals and the JSON columns in utf8mb4_general_ci (the collation of the tables; the connection of the server has
 * another one). Safe to run again. The version (4.26.12.02.300) is kept apart from the date versions of the official Germinate
 * migrations.
 */

UPDATE `images` i
  JOIN `storysteps` s ON s.`image_id` = i.`id`
SET i.`description` = s.`description`
WHERE i.`path` = CONCAT('upload/', i.`description`) COLLATE utf8mb4_general_ci AND s.`description` IS NOT NULL AND s.`description` <> '';

UPDATE `images` i
  JOIN `stories` st ON st.`image_id` = i.`id`
SET i.`description` = st.`description`
WHERE i.`path` = CONCAT('upload/', i.`description`) COLLATE utf8mb4_general_ci AND st.`description` IS NOT NULL AND st.`description` <> '';

INSERT INTO `imagetags` (`tag_name`)
SELECT MIN(jt.`tag`)
FROM `stories` st,
     JSON_TABLE(st.`tags`, '$[*]' COLUMNS (`tag` varchar(255) COLLATE utf8mb4_general_ci PATH '$')) jt
WHERE st.`tags` IS NOT NULL
  AND NOT EXISTS (SELECT 1 FROM `imagetags` it WHERE LOWER(it.`tag_name`) = LOWER(jt.`tag`))
GROUP BY LOWER(jt.`tag`);

INSERT IGNORE INTO `image_to_tags` (`image_id`, `imagetag_id`)
SELECT si.`image_id`, (SELECT MIN(it.`id`) FROM `imagetags` it WHERE LOWER(it.`tag_name`) = LOWER(jt.`tag`))
FROM (SELECT `id` AS `story_id`, `image_id` FROM `stories` WHERE `image_id` IS NOT NULL
      UNION
      SELECT `story_id`, `image_id` FROM `storysteps` WHERE `image_id` IS NOT NULL) si
  JOIN `stories` st ON st.`id` = si.`story_id`,
  JSON_TABLE(st.`tags`, '$[*]' COLUMNS (`tag` varchar(255) COLLATE utf8mb4_general_ci PATH '$')) jt
WHERE st.`tags` IS NOT NULL;
