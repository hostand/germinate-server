/*
 * COUSIN: INSTCODE, GENUS and ACCENUMB identify a germplasm. A germplasm without a PUID gets "INSTCODE:GENUS:ACCENUMB"
 * in upper case (only when all three are known; a PUID that exists is left as it is). GENUS: the MCPD one, else the
 * genus of its taxonomy; ACCENUMB: the MCPD one, else the germplasm name. New germplasm get it from the server after
 * each import and edit (CousinPuid).
 * The version (4.26.12.08.100) is kept apart from the date versions of the official Germinate migrations.
 */
UPDATE `mcpd` m
  JOIN `germinatebase` g ON g.`id` = m.`germinatebase_id`
  LEFT JOIN `taxonomies` t ON t.`id` = g.`taxonomy_id`
SET m.`puid` = UPPER(CONCAT(TRIM(m.`instcode`), ':', TRIM(COALESCE(NULLIF(TRIM(m.`genus`), ''), t.`genus`)), ':', TRIM(COALESCE(NULLIF(TRIM(m.`accenumb`), ''), g.`name`))))
WHERE (m.`puid` IS NULL OR TRIM(m.`puid`) = '')
  AND NULLIF(TRIM(m.`instcode`), '') IS NOT NULL
  AND NULLIF(TRIM(COALESCE(NULLIF(TRIM(m.`genus`), ''), t.`genus`)), '') IS NOT NULL
  AND NULLIF(TRIM(COALESCE(NULLIF(TRIM(m.`accenumb`), ''), g.`name`)), '') IS NOT NULL;
