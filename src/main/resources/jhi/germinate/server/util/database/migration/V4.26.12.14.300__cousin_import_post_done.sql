-- COUSIN: the steps after an import (permissions, data resources, WIEWS, PUID, PDCI, dataset counts) done for this job.
-- The importer marks its job completed itself, so the checker never saw it finish and these steps did not run.
-- The jobs before this: done (not run again), except the last pedigree import of the dev database, if any, left to the checker.
ALTER TABLE `data_import_jobs` ADD COLUMN `cousin_post_import_done` TINYINT(1) NOT NULL DEFAULT 0;
UPDATE `data_import_jobs` SET `cousin_post_import_done` = 1;
