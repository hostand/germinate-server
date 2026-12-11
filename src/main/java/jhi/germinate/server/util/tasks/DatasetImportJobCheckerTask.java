/*
 *  Copyright 2018 Information and Computational Sciences,
 *  The James Hutton Institute.
 *
 *  Licensed under the Apache License, Version 2.0 (the "License");
 *  you may not use this file except in compliance with the License.
 *  You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 *  Unless required by applicable law or agreed to in writing, software
 *  distributed under the License is distributed on an "AS IS" BASIS,
 *  WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *  See the License for the specific language governing permissions and
 *  limitations under the License.
 */

package jhi.germinate.server.util.tasks;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import jhi.germinate.server.Database;
import jhi.germinate.server.database.codegen.enums.DataImportJobsStatus;
import jhi.germinate.server.database.codegen.routines.DatasetMeta;
import jhi.germinate.server.database.pojo.ImportResult;
import jhi.germinate.server.util.*;
import jhi.germinate.server.util.importer.CousinImportPermissions;
import org.jooq.DSLContext;

import java.io.*;
import java.nio.file.Files;
import java.sql.*;
import java.util.List;

import static jhi.germinate.server.database.codegen.tables.DataImportJobs.*;

public class DatasetImportJobCheckerTask implements Runnable
{
	@Override
	public void run()
	{
		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);
			int[] counter = {0};
			context.selectFrom(DATA_IMPORT_JOBS)
				   .where(DATA_IMPORT_JOBS.STATUS.notEqual(DataImportJobsStatus.completed))
				   .forEach(j -> {
					   try
					   {
						   // COUSIN: the imports from Genesys run in this server (CousinGenesysImport), not by the scheduler:
						   // only one left waiting or running by an earlier run of the server is failed
						   if (CousinGenesysImport.isJob(j.getJobId()))
						   {
							   CousinGenesysImport.failOrphan(j);
							   return;
						   }

						   boolean finished = ApplicationListener.SCHEDULER.isJobFinished(j.getJobId());

						   if (finished && j.getStatus() == DataImportJobsStatus.running)
						   {
							   j.setStatus(DataImportJobsStatus.completed);
							   counter[0]++;

							   String uuid = j.getUuid();
							   File jobFolder = ApplicationListener.getFromExternal(uuid, "async");

							   // Check if the json status file exists
							   File json = new File(jobFolder, uuid + ".json");
							   if (json.exists() && json.isFile())
							   {
								   try (BufferedReader br = Files.newBufferedReader(json.toPath()))
								   {
									   // Parse it
									   List<ImportResult> feedback = new Gson().fromJson(br, new TypeToken<List<ImportResult>>()
									   {
									   }.getType());

									   // Save it
									   j.setFeedback(feedback.toArray(new ImportResult[0]));
								   }
								   catch (IOException e)
								   {
									   e.printStackTrace();
								   }
							   }
							   else
							   {
								   // Set it to an empty array if no file exists
								   j.setFeedback(new ImportResult[0]);
							   }

							   j.store(DATA_IMPORT_JOBS.STATUS, DATA_IMPORT_JOBS.FEEDBACK);

						   // COUSIN: an import done (not the check of its file): its user and its groups get the permission on its
						   // datasets when they are not public
						   if (Boolean.TRUE.equals(j.getImported()))
						   {
							   CousinImportPermissions.grant(context, j.getId(), j.getUserId(), j.getDatasetstateId());
							   // COUSIN: the backups of the import (its data resources) take the state of their datasets
							   CousinFileresources.syncWithDatasets(context);
							   // COUSIN: the institutions of the import completed from FAO WIEWS by their code
							   CousinWiewsInstitutions.fillAfterImport(j.getId());
							   // COUSIN: germplasm without PUID get INSTCODE:GENUS:ACCENUMB
							   CousinPuid.fillAll();
							   // COUSIN: the PDCI calculated again once no import is busy
							   CousinPdci.request();
						   }
						   }
					   }
					   catch (Exception e)
					   {
						   e.printStackTrace();
					   }
				   });

			if (counter[0] > 0) {
				// Update the dataset counts
				DatasetMeta procedure = new DatasetMeta();
				procedure.execute(context.configuration());
			}
		}
		catch (SQLException e)
		{
			e.printStackTrace();
		}
	}
}