/*
 * COUSIN: data stories get tags (free texts, to group and filter the stories).
 *
 * `stories`.`tags`: JSON array of texts (trimmed, at most 20, each at most 50 characters, no repeats ignoring case:
 * checked by the server), NULL when none. The stories already there get none.
 *
 * The view `view_table_stories` (story_tags) is recreated at every start from init/views_procedures.sql.
 * The version (4.26.12.02.200) is kept apart from the date versions of the official Germinate migrations.
 */

ALTER TABLE `stories`
  ADD COLUMN `tags` json NULL DEFAULT NULL AFTER `description`;
