/*
 * COUSIN: the units of the traits and climates: the existing ones cleaned, then a preset of common units.
 *
 * 1. Dates and categories have no unit: it is removed from such traits and climates. The unit "Date" (d), made by
 *    imports, is deleted when nothing uses it any more ("d" is the day).
 * 2. Spellings of the same unit (cousin_unit_aliases: name and abbreviation must both match) become one unit, with the
 *    name and abbreviation of the preset; the traits and climates of the others point to it. No recorded value changes.
 *    Any unit that is not recognised stays as it is.
 * 3. The preset units that are missing are added (neither the name nor the abbreviation exists yet).
 *
 * Abbreviations are compared byte by byte: the collation does not tell mg from Mg.
 * Idempotent, and by name, never by id: it runs on new and on existing databases.
 */

DROP TEMPORARY TABLE IF EXISTS `cousin_unit_presets`, `cousin_unit_aliases`, `cousin_unit_map`, `cousin_unit_keep`;

CREATE TEMPORARY TABLE `cousin_unit_presets` (
  `position`     int          NOT NULL AUTO_INCREMENT PRIMARY KEY,
  `name`         varchar(255) NOT NULL,
  `abbreviation` char(10)     NOT NULL,
  `description`  varchar(255) NOT NULL
) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci;

INSERT INTO `cousin_unit_presets` (`name`, `abbreviation`, `description`) VALUES
  -- Length and area
  ('micrometre', 'µm', 'Length: one millionth of a metre'),
  ('millimetre', 'mm', 'Length; for precipitation and irrigation, 1 mm = 1 litre per square metre'),
  ('centimetre', 'cm', 'Length: one hundredth of a metre'),
  ('metre', 'm', 'Length'),
  ('kilometre', 'km', 'Length: 1000 metres'),
  ('square millimetre', 'mm²', 'Area'),
  ('square centimetre', 'cm²', 'Area'),
  ('square metre', 'm²', 'Area'),
  ('hectare', 'ha', 'Area: 10 000 square metres'),
  -- Mass and volume
  ('microgram', 'µg', 'Mass: one millionth of a gram'),
  ('milligram', 'mg', 'Mass: one thousandth of a gram'),
  ('gram', 'g', 'Mass'),
  ('kilogram', 'kg', 'Mass: 1000 grams'),
  ('tonne', 't', 'Mass: 1000 kilograms'),
  ('millilitre', 'mL', 'Volume: one thousandth of a litre'),
  ('litre', 'L', 'Volume'),
  -- Yield and application rates
  ('gram per square metre', 'g/m²', 'Mass per area'),
  ('kilogram per hectare', 'kg/ha', 'Mass per area, such as yield or fertilizer rate'),
  ('tonne per hectare', 't/ha', 'Mass per area, such as yield'),
  ('litre per hectare', 'L/ha', 'Volume per area, such as spray rate'),
  ('kilogram per hectolitre', 'kg/hL', 'Mass per volume, such as test weight of grain'),
  ('gram per plant', 'g/plant', 'Mass per plant'),
  -- Counts per area
  ('plants per square metre', 'plants/m²', 'Number of plants per area'),
  ('spikes per square metre', 'spikes/m²', 'Number of spikes per area'),
  ('seeds per square metre', 'seeds/m²', 'Number of seeds per area'),
  -- Proportion and concentration
  ('percent', '%', 'Parts per hundred'),
  ('gram per kilogram', 'g/kg', 'Mass fraction'),
  ('milligram per kilogram', 'mg/kg', 'Mass fraction: parts per million'),
  ('milligram per litre', 'mg/L', 'Mass concentration'),
  ('millimole per litre', 'mmol/L', 'Amount concentration'),
  -- Time
  ('minute', 'min', 'Time'),
  ('hour', 'h', 'Time'),
  ('day', 'd', 'Time'),
  ('days after sowing', 'DAS', 'Number of days since the sowing date'),
  ('days after emergence', 'DAE', 'Number of days since the emergence date'),
  -- Weather
  ('degree Celsius', '°C', 'Temperature'),
  ('degree Celsius day', '°C d', 'Thermal time (growing degree days)'),
  ('metre per second', 'm/s', 'Speed, such as wind speed'),
  ('degree', '°', 'Angle, such as wind direction or slope'),
  ('hectopascal', 'hPa', 'Pressure, such as atmospheric pressure'),
  ('kilopascal', 'kPa', 'Pressure, such as vapour pressure deficit'),
  ('watt per square metre', 'W/m²', 'Irradiance'),
  ('megajoule per square metre', 'MJ/m²', 'Radiant energy per area, such as solar radiation over a period'),
  ('micromole per square metre per second', 'µmol/m²/s', 'Photon flux density, such as photosynthetically active radiation (PAR)'),
  ('millimetre per day', 'mm/d', 'Daily water depth, such as evapotranspiration'),
  -- Soil and physiology
  ('decisiemens per metre', 'dS/m', 'Electrical conductivity, such as soil salinity'),
  ('gram per cubic centimetre', 'g/cm³', 'Density, such as soil bulk density'),
  ('centimole of charge per kilogram', 'cmol(+)/kg', 'Cation exchange capacity'),
  ('megapascal', 'MPa', 'Pressure, such as water potential or soil penetration resistance'),
  ('millimole per square metre per second', 'mmol/m²/s', 'Flux density, such as stomatal conductance or transpiration'),
  ('SPAD unit', 'SPAD', 'Relative chlorophyll content measured with a SPAD meter'),
  ('pH', 'pH', 'Acidity or alkalinity, on the pH scale');

-- The spellings found in imported data, and the likely variants of them
CREATE TEMPORARY TABLE `cousin_unit_aliases` (
  `alias`              varchar(255) NOT NULL,
  `alias_abbreviation` char(10)     NOT NULL,
  `name`               varchar(255) NOT NULL
) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci;

INSERT INTO `cousin_unit_aliases` (`alias`, `alias_abbreviation`, `name`) VALUES
  ('centimeter', 'cm', 'centimetre'),
  ('centimeters', 'cm', 'centimetre'),
  ('centimetres', 'cm', 'centimetre'),
  ('millimeter', 'mm', 'millimetre'),
  ('millimeters', 'mm', 'millimetre'),
  ('millimetres', 'mm', 'millimetre'),
  ('milimiter', 'mm', 'millimetre'),
  ('milimiters', 'mm', 'millimetre'),
  ('millimiter', 'mm', 'millimetre'),
  ('millimiters', 'mm', 'millimetre'),
  ('milimeter', 'mm', 'millimetre'),
  ('milimeters', 'mm', 'millimetre'),
  ('meter', 'm', 'metre'),
  ('meters', 'm', 'metre'),
  ('metres', 'm', 'metre'),
  ('grams', 'g', 'gram'),
  ('kilograms', 'kg', 'kilogram'),
  ('percentage', '%', 'percent'),
  ('hours', 'h', 'hour'),
  ('days', 'd', 'day'),
  ('days', 'DAS', 'days after sowing'),
  -- The ring above (U+02DA) and the ordinal indicator (U+00BA) typed in place of the degree sign (U+00B0)
  ('Celsius degree', '˚C', 'degree Celsius'),
  ('Celsius degree', 'ºC', 'degree Celsius'),
  ('Celsius degree', '°C', 'degree Celsius'),
  ('Celsius degrees', '˚C', 'degree Celsius'),
  ('Celsius degrees', 'ºC', 'degree Celsius'),
  ('Celsius degrees', '°C', 'degree Celsius'),
  ('degree Celsius', '˚C', 'degree Celsius'),
  ('degree Celsius', 'ºC', 'degree Celsius'),
  ('degrees Celsius', '˚C', 'degree Celsius'),
  ('degrees Celsius', 'ºC', 'degree Celsius'),
  ('degrees Celsius', '°C', 'degree Celsius'),
  ('meter per second', 'm/s', 'metre per second'),
  ('meters per second', 'm/s', 'metre per second'),
  ('metres per second', 'm/s', 'metre per second');

INSERT INTO `cousin_unit_aliases` (`alias`, `alias_abbreviation`, `name`)
SELECT `name`, `abbreviation`, `name` FROM `cousin_unit_presets`;

-- 1. No unit for dates and categories

UPDATE `phenotypes` SET `unit_id` = NULL WHERE `datatype` IN ('date', 'categorical') AND `unit_id` IS NOT NULL;
UPDATE `climates` SET `unit_id` = NULL WHERE `datatype` IN ('date', 'categorical') AND `unit_id` IS NOT NULL;

DELETE FROM `units`
WHERE `unit_name` = 'Date' AND BINARY `unit_abbreviation` = BINARY 'd'
  AND NOT EXISTS (SELECT 1 FROM `phenotypes` p WHERE p.`unit_id` = `units`.`id`)
  AND NOT EXISTS (SELECT 1 FROM `climates` c WHERE c.`unit_id` = `units`.`id`);

-- 2. One unit for the spellings of the same unit: the oldest one stays

CREATE TEMPORARY TABLE `cousin_unit_map` (
  `unit_id`     int          NOT NULL PRIMARY KEY,
  `name`        varchar(255) NOT NULL,
  `description` mediumtext   NULL
) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci;

-- A description that only repeats the name says nothing: the one of the preset takes its place
INSERT INTO `cousin_unit_map` (`unit_id`, `name`, `description`)
SELECT DISTINCT u.`id`, a.`name`,
       IF(TRIM(u.`unit_description`) IN ('', u.`unit_name`) OR u.`unit_description` LIKE '[DUMMY]%', NULL, u.`unit_description`)
FROM `units` u
       JOIN `cousin_unit_aliases` a ON a.`alias` = TRIM(u.`unit_name`) AND BINARY a.`alias_abbreviation` = BINARY TRIM(u.`unit_abbreviation`);

CREATE TEMPORARY TABLE `cousin_unit_keep` (
  `name`        varchar(255) NOT NULL PRIMARY KEY,
  `unit_id`     int          NOT NULL,
  `description` mediumtext   NULL
) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci;

INSERT INTO `cousin_unit_keep` (`name`, `unit_id`, `description`)
SELECT `name`, MIN(`unit_id`), MAX(`description`) FROM `cousin_unit_map` GROUP BY `name`;

UPDATE `phenotypes` p
  JOIN `cousin_unit_map` m ON m.`unit_id` = p.`unit_id`
  JOIN `cousin_unit_keep` k ON k.`name` = m.`name`
SET p.`unit_id` = k.`unit_id`
WHERE p.`unit_id` <> k.`unit_id`;

UPDATE `climates` c
  JOIN `cousin_unit_map` m ON m.`unit_id` = c.`unit_id`
  JOIN `cousin_unit_keep` k ON k.`name` = m.`name`
SET c.`unit_id` = k.`unit_id`
WHERE c.`unit_id` <> k.`unit_id`;

DELETE u FROM `units` u
  JOIN `cousin_unit_map` m ON m.`unit_id` = u.`id`
  JOIN `cousin_unit_keep` k ON k.`name` = m.`name`
WHERE u.`id` <> k.`unit_id`;

UPDATE `units` u
  JOIN `cousin_unit_keep` k ON k.`unit_id` = u.`id`
  JOIN `cousin_unit_presets` p ON p.`name` = k.`name`
SET u.`unit_name` = p.`name`, u.`unit_abbreviation` = p.`abbreviation`, u.`unit_description` = COALESCE(k.`description`, p.`description`);

-- 3. The missing units of the preset

INSERT INTO `units` (`unit_name`, `unit_abbreviation`, `unit_description`)
SELECT p.`name`, p.`abbreviation`, p.`description`
FROM `cousin_unit_presets` p
WHERE NOT EXISTS (SELECT 1 FROM `units` u WHERE u.`unit_name` = p.`name` OR BINARY u.`unit_abbreviation` = BINARY p.`abbreviation`)
ORDER BY p.`position`;

DROP TEMPORARY TABLE IF EXISTS `cousin_unit_presets`, `cousin_unit_aliases`, `cousin_unit_map`, `cousin_unit_keep`;
