/*
 * COUSIN: hidden datasets are visible to their creator and the administrators only (DatasetTableResource.
 * getVisibilityCondition): the permissions count for private datasets only. An import sets the creator of its datasets
 * (the importing user; CousinImportPermissions). The descriptions of the states say so.
 */
UPDATE `datasetstates` SET `description` = 'Private datasets are visible to administrators and to the users and user groups given a permission on them. Imported as private, the importing user (and the user groups chosen with the import) get the permission automatically.' WHERE `name` = 'private';
UPDATE `datasetstates` SET `description` = 'Hidden datasets are visible only to their creator (the user who created or imported them) and to administrators. Permissions do not apply to them.' WHERE `name` = 'hidden';
