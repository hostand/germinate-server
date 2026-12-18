-- COUSIN: the role of who created a dataset is "Data Submitter" (datasets are not only uploaded)
UPDATE `datasetcollaborators` SET `collaborator_roles` = 'Data Submitter' WHERE `collaborator_roles` = 'Data Uploader';
