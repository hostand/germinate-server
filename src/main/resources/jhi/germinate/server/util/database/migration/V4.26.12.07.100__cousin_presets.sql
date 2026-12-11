/*
 * COUSIN: presets of every new or updated Germinate of the project.
 *
 * 1. The flagship crop groups (germplasm groups Wheat, Barley, Pea, Lettuce, Brassicas): public reference groups, so
 *    they are the featured groups of the home page, each with its icon as its group image. The SVG files are copied to
 *    <data directory>/images/database/upload/ at startup when missing (DatabaseUpdateFixer.installPresetImages).
 * 2. The project partners: one institution and one location (existing location type "datasets") per partner, and the
 *    public location group "Project partners" holding these locations.
 *    Addresses: the ones registered for the project (CORDIS, grant 101135314); FOAG: its own office in Bern.
 *    Coordinates: approximate geocoding of these addresses (coordinate_uncertainty in metres). BioCrop Innovations:
 *    address not confirmed (Manresa), hence the large uncertainty.
 * 3. The data resource types the front end relies on: Template (the import templates of the sidebar), Video and
 *    Document (the media of the project). Formerly migration 4.26.11.24.100, now part of the presets.
 *
 * Idempotent: nothing is added twice (same name and type), nothing that exists is changed, so it runs on new and on
 * existing databases (where these groups may already have been made by hand).
 * The version (4.26.12.07.100) is kept apart from the date versions of the official Germinate migrations.
 */

-- 1. The flagship crop groups

DROP TEMPORARY TABLE IF EXISTS `cousin_preset_crops`;
CREATE TEMPORARY TABLE `cousin_preset_crops` (
  `name`        varchar(255) NOT NULL,
  `description` mediumtext   NOT NULL,
  `icon`        varchar(255) NOT NULL,
  `position`    int          NOT NULL
) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci;

INSERT INTO `cousin_preset_crops` (`name`, `description`, `icon`, `position`) VALUES
  ('Wheat', 'The flagship crops include the major European and global staple food crop wheat (Triticum aestivum)', 'group-icon-wheat.svg', 1),
  ('Barley', 'Barley is the cereal with the third highest European production (Hordeum vulgare)', 'group-icon-barley.svg', 2),
  ('Pea', 'Pea is the major pulse crop in Europe in terms of cropping area and economic importance (Pisum sativum)', 'group-icon-pea.svg', 3),
  ('Lettuce', 'Is the most important of the leafy vegetable crops (Lactuca sativa)', 'group-icon-lettuce.svg', 4),
  ('Brassicas', 'There are two important Brassica species cultivated in Europe (B. oleracea and B. napus)', 'group-icon-brassicas.svg', 5);

INSERT INTO `groups` (`grouptype_id`, `name`, `description`, `visibility`, `is_reference`)
SELECT gt.`id`, c.`name`, c.`description`, 1, 1
FROM `cousin_preset_crops` c
       JOIN `grouptypes` gt ON gt.`target_table` = 'germinatebase'
WHERE NOT EXISTS (SELECT 1 FROM `groups` g WHERE g.`grouptype_id` = gt.`id` AND g.`name` = c.`name`)
ORDER BY c.`position`;

-- Their icon as their group image (only for a group without an image yet)
INSERT INTO `images` (`imagetype_id`, `foreign_id`, `description`, `path`)
SELECT t.`id`, g.`id`, g.`name`, CONCAT('upload/', c.`icon`)
FROM `cousin_preset_crops` c
       JOIN `grouptypes` gt ON gt.`target_table` = 'germinatebase'
       JOIN `groups` g ON g.`grouptype_id` = gt.`id` AND g.`name` = c.`name`
       JOIN `imagetypes` t ON t.`reference_table` = 'groups'
WHERE NOT EXISTS (SELECT 1 FROM `images` i WHERE i.`imagetype_id` = t.`id` AND i.`foreign_id` = g.`id`);

DROP TEMPORARY TABLE IF EXISTS `cousin_preset_crops`;

-- 2. The project partners

DROP TEMPORARY TABLE IF EXISTS `cousin_preset_partners`;
CREATE TEMPORARY TABLE `cousin_preset_partners` (
  `name`        varchar(255)   NOT NULL,
  `acronym`     varchar(20)    NOT NULL,
  `country`     char(2)        NOT NULL,
  `address`     varchar(255)   NOT NULL,
  `latitude`    decimal(64,10) NOT NULL,
  `longitude`   decimal(64,10) NOT NULL,
  `uncertainty` int            NOT NULL
) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci;

INSERT INTO `cousin_preset_partners` (`name`, `acronym`, `country`, `address`, `latitude`, `longitude`, `uncertainty`) VALUES
  ('Universidad Rey Juan Carlos', 'URJC', 'ES', 'Calle Tulipán s/n, 28933 Móstoles, Spain', 40.3359, -3.8774, 500),
  ('Universidade Católica Portuguesa', 'UCP', 'PT', 'Palma de Cima, 1649-023 Lisboa, Portugal', 38.7487, -9.1700, 500),
  ('BETA Technological Centre (UVic-UCC)', 'UVIC-UCC', 'ES', 'Carrer Perot Rocaguinarda 17, 08500 Vic, Spain', 41.9355, 2.2480, 500),
  ('Centre for Research in Agricultural Genomics', 'CRAG', 'ES', 'Campus UAB, Edifici CRAG, Bellaterra, 08193 Cerdanyola del Vallès, Spain', 41.4980, 2.1104, 500),
  ('Rete Semi Rurali ETS', 'RSR', 'IT', 'Piazza Brunelleschi 8, 50018 Scandicci (FI), Italy', 43.7547, 11.1887, 500),
  ('Leibniz Institute of Plant Genetics and Crop Plant Research', 'IPK', 'DE', 'Corrensstraße 3, 06466 Seeland OT Gatersleben, Germany', 51.8226, 11.2866, 500),
  ('Wageningen University & Research', 'WUR', 'NL', 'Droevendaalsesteeg 4, 6708 PB Wageningen, Netherlands', 51.9867, 5.6657, 500),
  ('Consejo Superior de Investigaciones Científicas', 'CSIC', 'ES', 'Calle Serrano 117, 28006 Madrid, Spain', 40.4417, -3.6871, 500),
  ('Environmental Social Science Research Group', 'ESSRG', 'HU', 'Nádor utca 9, 1051 Budapest, Hungary', 47.5005, 19.0484, 500),
  ('European Plant Science Organisation', 'EPSO', 'BE', 'Rue de l''Industrie 4, 1000 Brussels, Belgium', 50.8418, 4.3706, 500),
  ('Formica Blu', 'FB', 'IT', 'Via Nazario Sauro 2, 40121 Bologna, Italy', 44.4975, 11.3389, 500),
  ('Asociación Aprisco', 'APRI', 'ES', 'Palacio Viejo de Las Corchuelas, EX-208 km 32, 10694 Torrejón el Rubio, Spain', 39.8440, -5.9750, 3000),
  ('Aristotle University of Thessaloniki', 'AUTH', 'GR', 'Aristotle University Campus, 546 36 Thessaloniki, Greece', 40.6305, 22.9586, 500),
  ('Nordic Seeds AS', 'NOS', 'DK', 'Kornmarken 1, 8464 Galten, Denmark', 56.1587, 9.9104, 1000),
  ('Institut de l''Agriculture et de l''Alimentation Biologiques', 'ITAB', 'FR', '149 Rue de Bercy, 75012 Paris, France', 48.8399, 2.3786, 500),
  ('Università di Catania', 'UNICT', 'IT', 'Piazza Università 2, 95131 Catania, Italy', 37.5036, 15.0874, 500),
  ('Agrártudományi Kutatóközpont', 'ATK', 'HU', 'Brunszvik u. 2, 2462 Martonvásár, Hungary', 47.3157, 18.7838, 500),
  ('Ceratium BV', 'CERATIUM', 'NL', 'Veemkade 240, 1019 HD Amsterdam, Netherlands', 52.3757, 4.9265, 500),
  ('BioCrop Innovations', 'BCROP', 'ES', 'Manresa, Spain', 41.7286, 1.8262, 5000),
  ('Federal Office for Agriculture', 'FOAG', 'CH', 'Schwarzenburgstrasse 165, 3003 Bern, Switzerland', 46.9330, 7.4197, 500),
  ('Forschungsinstitut für Biologischen Landbau', 'FiBL', 'CH', 'Ackerstrasse 113, 5070 Frick, Switzerland', 47.5097, 8.0238, 500),
  ('Getreidezüchtung Peter Kunz', 'GZPK', 'CH', 'Seestrasse 6, 8714 Feldbach, Switzerland', 47.2394, 8.7880, 500),
  ('Cybiome', 'CYBI', 'CH', 'Pfeffingerstrasse 85, 4053 Basel, Switzerland', 47.5398, 7.5853, 500),
  ('University of Lausanne', 'UNIL', 'CH', 'Quartier UNIL-Centre, Bâtiment Unicentre, 1015 Lausanne, Switzerland', 46.5221, 6.5848, 500),
  ('The James Hutton Institute', 'JHI', 'GB', 'Errol Road, Invergowrie, Dundee DD2 5DA, United Kingdom', 56.4566, -3.0697, 500);

-- The institutions (one with the same name is kept as it is)
INSERT INTO `institutions` (`name`, `acronym`, `country_id`, `address`)
SELECT p.`name`, p.`acronym`, c.`id`, p.`address`
FROM `cousin_preset_partners` p
       LEFT JOIN `countries` c ON c.`country_code2` = p.`country`
WHERE NOT EXISTS (SELECT 1 FROM `institutions` i WHERE i.`name` = p.`name`);

-- Their locations (existing type datasets)
INSERT INTO `locations` (`locationtype_id`, `country_id`, `site_name`, `site_name_short`, `latitude`, `longitude`,
                         `coordinate_uncertainty`, `coordinate_datum`, `georeferencing_method`)
SELECT lt.`id`, COALESCE(c.`id`, 0), p.`name`, p.`acronym`, p.`latitude`, p.`longitude`, p.`uncertainty`, 'WGS84',
       'Approximate geocoding of the registered address'
FROM `cousin_preset_partners` p
       JOIN `locationtypes` lt ON lt.`name` = 'datasets'
       LEFT JOIN `countries` c ON c.`country_code2` = p.`country`
WHERE NOT EXISTS (SELECT 1 FROM `locations` l WHERE l.`locationtype_id` = lt.`id` AND l.`site_name` = p.`name`);

-- The group "Project partners" and its members
INSERT INTO `groups` (`grouptype_id`, `name`, `description`, `visibility`, `is_reference`)
SELECT gt.`id`, 'Project partners', 'The institutions of the COUSIN project partners and their locations', 1, 0
FROM `grouptypes` gt
WHERE gt.`target_table` = 'locations'
  AND NOT EXISTS (SELECT 1 FROM `groups` g WHERE g.`grouptype_id` = gt.`id` AND g.`name` = 'Project partners');

INSERT INTO `groupmembers` (`foreign_id`, `group_id`)
SELECT l.`id`, g.`id`
FROM `cousin_preset_partners` p
       JOIN `locationtypes` lt ON lt.`name` = 'datasets'
       JOIN `locations` l ON l.`locationtype_id` = lt.`id` AND l.`site_name` = p.`name`
       JOIN `grouptypes` gt ON gt.`target_table` = 'locations'
       JOIN `groups` g ON g.`grouptype_id` = gt.`id` AND g.`name` = 'Project partners'
WHERE NOT EXISTS (SELECT 1 FROM `groupmembers` m WHERE m.`group_id` = g.`id` AND m.`foreign_id` = l.`id`);

DROP TEMPORARY TABLE IF EXISTS `cousin_preset_partners`;

-- 3. The data resource types (one with the same name is kept as it is, with its id)

INSERT INTO `fileresourcetypes` (`name`, `description`, `created_on`)
SELECT 'Template', 'Blank template for data importation.', NOW() FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM `fileresourcetypes` WHERE `name` = 'Template');

INSERT INTO `fileresourcetypes` (`name`, `description`, `created_on`)
SELECT 'Video', 'Project related videos.', NOW() FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM `fileresourcetypes` WHERE `name` = 'Video');

INSERT INTO `fileresourcetypes` (`name`, `description`, `created_on`)
SELECT 'Document', 'Projects documents', NOW() FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM `fileresourcetypes` WHERE `name` = 'Document');
