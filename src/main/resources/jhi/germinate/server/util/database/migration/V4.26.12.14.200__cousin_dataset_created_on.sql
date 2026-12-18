/*
 * COUSIN: datasets added with the dataset modal (POST dataset) were stored without a date of creation (the request's
 * empty one replaced the default of the column); fixed in DatasetResource. Those already there: their last update.
 */
UPDATE `datasets` SET `created_on` = COALESCE(`updated_on`, NOW()) WHERE `created_on` IS NULL;
