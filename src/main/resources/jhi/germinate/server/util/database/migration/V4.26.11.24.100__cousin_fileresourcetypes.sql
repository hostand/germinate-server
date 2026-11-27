/*
 * COUSIN: the data resource types the front end relies on (Template for the import templates of the sidebar, Video and
 * Document for the project). Each one only when no type of that name exists yet: existing databases keep the ones they
 * already have (and their ids), new databases get all three.
 * The version (4.26.11.24.100) is kept apart from the date versions of the official Germinate migrations.
 */
INSERT INTO `fileresourcetypes` (`name`, `description`, `created_on`)
SELECT 'Template', 'Blank template for data importation.', NOW() FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM `fileresourcetypes` WHERE `name` = 'Template');

INSERT INTO `fileresourcetypes` (`name`, `description`, `created_on`)
SELECT 'Video', 'Project related videos.', NOW() FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM `fileresourcetypes` WHERE `name` = 'Video');

INSERT INTO `fileresourcetypes` (`name`, `description`, `created_on`)
SELECT 'Document', 'Projects documents', NOW() FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM `fileresourcetypes` WHERE `name` = 'Document');
