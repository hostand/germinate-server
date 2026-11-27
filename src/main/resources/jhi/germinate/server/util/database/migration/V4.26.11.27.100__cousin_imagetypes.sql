/*
 * COUSIN: images of climates and of groups (as those of germplasm and traits). Their image types, each one only when no
 * type for that table exists yet: databases that already have one (e.g. the climates type added by hand) keep it and
 * its id, the others get it. The upload (ImageUploadResource) and the list of the images (view_table_images) know both
 * tables.
 * The version (4.26.11.27.100) is kept apart from the date versions of the official Germinate migrations.
 */
INSERT INTO `imagetypes` (`description`, `reference_table`, `created_on`)
SELECT 'Climate images', 'climates', NOW() FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM `imagetypes` WHERE `reference_table` = 'climates');

INSERT INTO `imagetypes` (`description`, `reference_table`, `created_on`)
SELECT 'Group images', 'groups', NOW() FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM `imagetypes` WHERE `reference_table` = 'groups');
