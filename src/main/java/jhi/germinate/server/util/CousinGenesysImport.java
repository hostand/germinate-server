package jhi.germinate.server.util;

import com.google.gson.JsonObject;
import jhi.germinate.server.Database;
import jhi.germinate.server.database.codegen.enums.*;
import jhi.germinate.server.database.codegen.tables.records.*;
import jhi.germinate.server.database.pojo.*;
import org.jooq.DSLContext;

import java.sql.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

import static jhi.germinate.server.database.codegen.tables.DataImportJobs.DATA_IMPORT_JOBS;
import static jhi.germinate.server.database.codegen.tables.Germinatebase.GERMINATEBASE;
import static jhi.germinate.server.database.codegen.tables.Groupmembers.GROUPMEMBERS;
import static jhi.germinate.server.database.codegen.tables.Groups.GROUPS;
import static jhi.germinate.server.database.codegen.tables.Grouptypes.GROUPTYPES;
import static jhi.germinate.server.database.codegen.tables.Mcpd.MCPD;

/**
 * COUSIN: accessions of Genesys (the selection of the Search page, "Genesys") made germplasm of Germinate, at most
 * MAX_ACCESSIONS at a time, all or none (one transaction), as an asynchronous job: a record of data_import_jobs (job id
 * JOB_ID, the "upload" tab of the asynchronous jobs of the web app) run by one thread, one import after the other.
 * <p>
 * start: the request checked (the number of accessions, the group: one of germplasm the user made, as adding members to
 * a group) and the job recorded (waiting); then, in the background:
 * 1. The accessions fetched from Genesys (a few at a time) and checked before anything is written: a triplet (INSTCODE,
 * GENUS, ACCENUMB); an ACCENUMB not yet in Germinate (as the MCPD import: the germplasm name and general identifier) nor
 * twice in the selection; not already in Germinate by its triplet or its DOI as PUID.
 * 2. In one transaction, per accession: the germplasm (name and general identifier ACCENUMB, display name ACCENAME else
 * ACCENUMB, an accession) and its MCPD record (ACCENUMB, GENUS); then the passport of Genesys as the passport endpoint
 * builds it (CousinGenesysPassport.build: only the values the checks take) written by the edit of the passport page
 * (CousinGermplasmEdit: INSTCODE, taxonomy, location, institutions, synonyms, PUID, ...), its attributes (Genesys UUID,
 * URL, PDCI, last update) and the group. Any error, or the job removed (cancelled) by its user: nothing is kept.
 * 3. After it: the PDCI of Germinate computed again (as after an import), in the background.
 * <p>
 * The job: completed and imported (stats.germplasm: the germplasm made); completed, not imported, with the refusals as
 * feedback (ERROR, message "reason|ACCENUMB[|why]", rowIndex: the position in the selection); failed (Genesys or the server);
 * cancelled. While it runs, its progress (PROGRESS: phase, done, total) goes with the jobs of the user (ImportJobResource).
 */
public class CousinGenesysImport
{
	public static final int    MAX_ACCESSIONS = 1000;
	/** The job id of the records of these imports (the scheduler of the importer doesn't know them) */
	public static final String JOB_ID         = "cousin-genesys";
	/** The original file name of the records of these imports (the web app shows its own text) */
	public static final String JOB_NAME       = "Genesys";

	private static final int FETCHES = 8;
	/** How often (accessions) the transaction checks the job was cancelled */
	private static final int CANCEL_CHECK = 20;

	/** One import at a time: the checks of one see what the one before it wrote */
	private static final ExecutorService RUNNER = Executors.newSingleThreadExecutor(r -> {
		Thread thread = new Thread(r, "cousin-genesys-import");
		thread.setDaemon(true);
		return thread;
	});

	/** The jobs waiting or running in this server, by job UUID */
	private static final Map<String, Progress> PROGRESS = new ConcurrentHashMap<>();

	public static class Request
	{
		public List<String> uuids;
		// null: no group
		public Integer      groupId;
		// "Include images": the thumbnails of the Genesys images of each accession as images of its germplasm
		public Boolean      images;
	}

	/** The progress of a job: phase (waiting, fetching, checking, images, saving), done of total */
	public static class Progress
	{
		public volatile String phase = "waiting";
		public final    AtomicInteger done = new AtomicInteger();
		public final    int total;

		Progress(int total)
		{
			this.total = total;
		}

		public Map<String, Object> toMap()
		{
			Map<String, Object> result = new LinkedHashMap<>();
			result.put("phase", phase);
			result.put("done", done.get());
			result.put("total", total);
			return result;
		}
	}

	/** An accession that can't be imported: nothing was written */
	public static class Problem
	{
		public String uuid;
		public String accenumb;
		public String reason;
		public String message;

		Problem(String uuid, String accenumb, String reason, String message)
		{
			this.uuid = uuid;
			this.accenumb = accenumb;
			this.reason = reason;
			this.message = message;
		}
	}

	public static class InvalidException extends Exception
	{
		public InvalidException(String message)
		{
			super(message);
		}
	}

	public static class ForbiddenException extends Exception
	{
	}

	/** Whether a record of data_import_jobs is one of these imports */
	public static boolean isJob(String jobId)
	{
		return JOB_ID.equals(jobId);
	}

	/** The progress of a job of this server; null: not waiting nor running here */
	public static Map<String, Object> progress(String uuid)
	{
		Progress progress = uuid == null ? null : PROGRESS.get(uuid);
		return progress == null ? null : progress.toMap();
	}

	/**
	 * A job of an earlier run of the server (waiting or running when it stopped): failed. Called by the checker of the
	 * import jobs.
	 */
	public static void failOrphan(DataImportJobsRecord job)
	{
		if (PROGRESS.containsKey(job.getUuid()))
			return;
		if (job.getStatus() != DataImportJobsStatus.waiting && job.getStatus() != DataImportJobsStatus.running)
			return;
		job.setStatus(DataImportJobsStatus.failed);
		job.setFeedback(new ImportResult[]{new ImportResult(ImportStatus.GENERIC_IO_ERROR, 0, "interrupted|", ImportResult.StatusType.ERROR)});
		job.store(DATA_IMPORT_JOBS.STATUS, DATA_IMPORT_JOBS.FEEDBACK);
	}

	/**
	 * Records the job and starts it in the background: { uuid } of the job. InvalidException: no accession or too many;
	 * ForbiddenException: the group isn't one the user can add to.
	 */
	public static Map<String, Object> start(DSLContext context, Request request, String token, Integer userId)
			throws InvalidException, ForbiddenException
	{
		List<String> uuids = request == null || request.uuids == null ? List.of() : request.uuids.stream().filter(Objects::nonNull).map(String::trim).filter(s -> !s.isEmpty()).distinct().collect(Collectors.toList());
		if (uuids.isEmpty())
			throw new InvalidException("No accession selected.");
		if (uuids.size() > MAX_ACCESSIONS)
			throw new InvalidException("At most " + MAX_ACCESSIONS + " accessions at a time.");

		// The group: of germplasm, made by the user (the rule of adding members to a group)
		Integer groupId = request.groupId;
		if (groupId != null && !groupAllowed(context, groupId, userId))
			throw new ForbiddenException();

		String jobUuid = UUID.randomUUID().toString();
		DataImportJobsRecord job = context.newRecord(DATA_IMPORT_JOBS);
		job.setUuid(jobUuid);
		job.setJobId(JOB_ID);
		job.setUserId(userId);
		job.setOriginalFilename(JOB_NAME);
		job.setIsUpdate(false);
		job.setDatasetstateId(1);
		job.setDatatype(DataImportJobsDatatype.mcpd);
		job.setStatus(DataImportJobsStatus.waiting);
		job.setImported(false);
		job.setVisibility(true);
		job.setCreatedOn(new Timestamp(System.currentTimeMillis()));
		job.store();

		Progress progress = new Progress(uuids.size());
		PROGRESS.put(jobUuid, progress);
		try
		{
			boolean images = request.images != null && request.images;
			RUNNER.submit(() -> runJob(jobUuid, uuids, groupId, images, token, userId, progress));
		}
		catch (RejectedExecutionException e)
		{
			PROGRESS.remove(jobUuid);
			job.setStatus(DataImportJobsStatus.failed);
			job.store(DATA_IMPORT_JOBS.STATUS);
			throw e;
		}

		Map<String, Object> result = new LinkedHashMap<>();
		result.put("uuid", jobUuid);
		result.put("total", uuids.size());
		return result;
	}

	/** The germplasm a job of the user made (its ids); null: no such job of the user, or nothing imported */
	public static List<Integer> importedIds(DSLContext context, String jobUuid, Integer userId)
	{
		Object stats = context.fetchValue("SELECT JSON_EXTRACT(stats, '$.germplasmIds') FROM data_import_jobs WHERE uuid = ? AND user_id = ? AND job_id = ? AND imported = 1", jobUuid, userId, JOB_ID);
		if (stats == null)
			return null;
		List<Integer> ids = new ArrayList<>();
		com.google.gson.JsonElement json = com.google.gson.JsonParser.parseString(stats.toString());
		if (json.isJsonArray())
			json.getAsJsonArray().forEach(e -> ids.add(e.getAsInt()));
		return ids;
	}

	/** The job in the background: its record updated with the outcome */
	private static void runJob(String jobUuid, List<String> uuids, Integer groupId, boolean images, String token, Integer userId, Progress progress)
	{
		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);
			// Removed (cancelled) while waiting
			if (cancelled(jobUuid))
				return;
			setStatus(context, jobUuid, DataImportJobsStatus.running, null, null, null);

			try
			{
				List<Map<String, Object>> imported = run(context, jobUuid, uuids, groupId, images, token, userId, progress);
				// The germplasm made: their number, and their ids (germplasmIds: not in ImportJobStats, read by importedIds);
				// the images brought with them
				Map<String, Object> stats = new LinkedHashMap<>();
				stats.put("germplasm", imported.size());
				stats.put("images", imported.stream().mapToInt(i -> (Integer) i.get("images")).sum());
				stats.put("germplasmIds", imported.stream().map(i -> i.get("germplasmId")).collect(Collectors.toList()));
				context.execute("UPDATE data_import_jobs SET stats = ? WHERE uuid = ?", new com.google.gson.Gson().toJson(stats), jobUuid);
				setStatus(context, jobUuid, DataImportJobsStatus.completed, true, new ImportResult[0], null);
				// The steps after an import (permissions, counts, PDCI...) at once
				CousinPostImport.runPending();
			}
			catch (RefusedException e)
			{
				setStatus(context, jobUuid, DataImportJobsStatus.completed, false, feedback(e.problems, uuids), null);
			}
			catch (CancelledException e)
			{
				// The delete of the job already marked it cancelled
			}
			catch (ForbiddenException e)
			{
				setStatus(context, jobUuid, DataImportJobsStatus.completed, false, new ImportResult[]{new ImportResult(ImportStatus.GENERIC_INVALID_REFERENCE, 0, "groupNotAllowed|", ImportResult.StatusType.ERROR)}, null);
			}
			catch (CousinGenesysPassport.GenesysException e)
			{
				setStatus(context, jobUuid, DataImportJobsStatus.failed, false, new ImportResult[]{new ImportResult(ImportStatus.GENERIC_IO_ERROR, 0, "genesys|" + e.status, ImportResult.StatusType.ERROR)}, null);
			}
			catch (Exception e)
			{
				e.printStackTrace();
				setStatus(context, jobUuid, DataImportJobsStatus.failed, false, new ImportResult[]{new ImportResult(ImportStatus.GENERIC_IO_ERROR, 0, "server|", ImportResult.StatusType.ERROR)}, null);
			}
		}
		catch (Exception e)
		{
			e.printStackTrace();
		}
		finally
		{
			PROGRESS.remove(jobUuid);
		}
	}

	/**
	 * The refusals as the feedback of the job: message "reason|ACCENUMB" (invalidPassport: "reason|ACCENUMB|why"), rowIndex
	 * the position in the selection (1 on)
	 */
	private static ImportResult[] feedback(List<Problem> problems, List<String> uuids)
	{
		return problems.stream()
					   .map(p -> new ImportResult(status(p.reason), uuids.indexOf(p.uuid) + 1, p.reason + "|" + (p.accenumb == null ? "" : p.accenumb) + ("invalidPassport".equals(p.reason) && p.message != null ? "|" + p.message : ""), ImportResult.StatusType.ERROR))
					   .toArray(ImportResult[]::new);
	}

	private static ImportStatus status(String reason)
	{
		switch (reason)
		{
			case "incompleteTriplet":
				return ImportStatus.MCPD_MISSING_FIELD;
			case "alreadyInGerminate":
				return ImportStatus.GENERIC_DUPLICATE_VALUE;
			case "duplicateAccenumb":
			case "duplicateInSelection":
				return ImportStatus.MCPD_DUPLICATE_ACCENUMB;
			default:
				return ImportStatus.GENERIC_INVALID_GERMPLASM;
		}
	}

	private static void setStatus(DSLContext context, String jobUuid, DataImportJobsStatus status, Boolean imported, ImportResult[] feedback, ImportJobStats stats)
	{
		DataImportJobsRecord job = context.selectFrom(DATA_IMPORT_JOBS).where(DATA_IMPORT_JOBS.UUID.eq(jobUuid)).fetchAny();
		// Gone, or cancelled by its user: left as it is
		if (job == null || job.getStatus() == DataImportJobsStatus.cancelled)
			return;
		job.setStatus(status);
		if (imported != null)
			job.setImported(imported);
		if (feedback != null)
			job.setFeedback(feedback);
		if (stats != null)
			job.setStats(stats);
		job.store();
	}

	/** Whether the job was removed by its user (the delete of an import job: cancelled, or hidden) */
	private static boolean cancelled(String jobUuid)
	{
		// Its own connection: outside the transaction of the import (which wouldn't see the change)
		try (Connection conn = Database.getConnection())
		{
			DataImportJobsRecord job = Database.getContext(conn).selectFrom(DATA_IMPORT_JOBS).where(DATA_IMPORT_JOBS.UUID.eq(jobUuid)).fetchAny();
			return job == null || job.getStatus() == DataImportJobsStatus.cancelled || Boolean.FALSE.equals(job.getVisibility());
		}
		catch (SQLException e)
		{
			e.printStackTrace();
			return false;
		}
	}

	private static boolean groupAllowed(DSLContext context, Integer groupId, Integer userId)
	{
		return context.fetchExists(context.selectOne()
										  .from(GROUPS)
										  .join(GROUPTYPES).on(GROUPTYPES.ID.eq(GROUPS.GROUPTYPE_ID))
										  .where(GROUPS.ID.eq(groupId))
										  .and(GROUPTYPES.TARGET_TABLE.eq("germinatebase"))
										  .and(GROUPS.CREATED_BY.eq(userId)));
	}

	/** Refusals: nothing was written */
	private static class RefusedException extends Exception
	{
		final List<Problem> problems;

		RefusedException(List<Problem> problems)
		{
			this.problems = problems;
		}
	}

	/** The job removed by its user: nothing was written */
	private static class CancelledException extends RuntimeException
	{
	}

	/** Imports the accessions: [{ uuid, germplasmId, name }] */
	private static List<Map<String, Object>> run(DSLContext context, String jobUuid, List<String> uuids, Integer groupId, boolean images, String token, Integer userId, Progress progress)
			throws RefusedException, ForbiddenException, CousinGenesysPassport.GenesysException
	{
		// The group again: it may have gone while the job waited
		if (groupId != null && !groupAllowed(context, groupId, userId))
			throw new ForbiddenException();

		// 1. The accessions from Genesys, a few at a time
		progress.phase = "fetching";
		Map<String, JsonObject> accessions = fetch(uuids, token, progress);
		if (cancelled(jobUuid))
			throw new CancelledException();

		// 1b. The checks, before anything is written
		progress.phase = "checking";
		progress.done.set(0);
		List<Problem> problems = new ArrayList<>();
		Set<String> names = new HashSet<>();
		context.select(GERMINATEBASE.NAME, GERMINATEBASE.GENERAL_IDENTIFIER).from(GERMINATEBASE).forEach(r -> {
			if (r.get(GERMINATEBASE.NAME) != null)
				names.add(r.get(GERMINATEBASE.NAME).trim().toLowerCase(Locale.ROOT));
			if (r.get(GERMINATEBASE.GENERAL_IDENTIFIER) != null)
				names.add(r.get(GERMINATEBASE.GENERAL_IDENTIFIER).trim().toLowerCase(Locale.ROOT));
		});
		Set<String> triplets = new HashSet<>();
		Set<String> puids = new HashSet<>();
		context.select(MCPD.INSTCODE, MCPD.GENUS, MCPD.ACCENUMB, MCPD.PUID).from(MCPD).forEach(r -> {
			if (r.get(MCPD.INSTCODE) != null && r.get(MCPD.GENUS) != null && r.get(MCPD.ACCENUMB) != null)
				triplets.add(triplet(r.get(MCPD.INSTCODE), r.get(MCPD.GENUS), r.get(MCPD.ACCENUMB)));
			if (r.get(MCPD.PUID) != null)
				puids.add(r.get(MCPD.PUID).trim().toLowerCase(Locale.ROOT));
		});

		Set<String> inSelection = new HashSet<>();
		for (String uuid : uuids)
		{
			JsonObject accession = accessions.get(uuid);
			String instcode = CousinGenesysPassport.accessionText(accession, "instituteCode");
			String genus = CousinGenesysPassport.accessionText(accession, "genus");
			String accenumb = CousinGenesysPassport.accessionText(accession, "accessionNumber");
			String doi = CousinGenesysPassport.accessionText(accession, "doi");

			if (instcode == null || genus == null || accenumb == null)
				problems.add(new Problem(uuid, accenumb, "incompleteTriplet", "INSTCODE, GENUS and ACCENUMB are required."));
			else if (triplets.contains(triplet(instcode, genus, accenumb)) || (doi != null && puids.stream().anyMatch(p -> p.endsWith(doi.toLowerCase(Locale.ROOT)))))
				problems.add(new Problem(uuid, accenumb, "alreadyInGerminate", accenumb + " is already in Germinate."));
			else if (names.contains(accenumb.toLowerCase(Locale.ROOT)))
				problems.add(new Problem(uuid, accenumb, "duplicateAccenumb", "A germplasm named " + accenumb + " is already in Germinate (ACCENUMB identifies the germplasm)."));
			else if (!inSelection.add(accenumb.toLowerCase(Locale.ROOT)))
				problems.add(new Problem(uuid, accenumb, "duplicateInSelection", accenumb + " is twice in the selection."));
			progress.done.incrementAndGet();
		}
		if (!problems.isEmpty())
			throw new RefusedException(problems);

		// 1c. The images (Include images): the thumbnails of the galleries, downloaded before the transaction
		Map<String, List<CousinGenesysImages.Downloaded>> thumbnails = new ConcurrentHashMap<>();
		// The files of the images saved: deleted when the transaction fails
		List<java.io.File> written = Collections.synchronizedList(new ArrayList<>());
		boolean committed = false;
		try
		{
			if (images)
			{
				progress.phase = "images";
				progress.done.set(0);
				downloadImages(uuids, token, progress, thumbnails);
				if (cancelled(jobUuid))
					throw new CancelledException();
			}

			// 2. One transaction: all or nothing
			progress.phase = "saving";
			progress.done.set(0);
			List<Map<String, Object>> imported = new ArrayList<>();
			try
			{
				context.transaction(configuration -> {
					DSLContext tx = configuration.dsl();
					int[] typeAndTag = images ? CousinGenesysImages.prepare(tx) : null;
					for (String uuid : uuids)
					{
						if (progress.done.get() % CANCEL_CHECK == 0 && cancelled(jobUuid))
							throw new CancelledException();
						JsonObject accession = accessions.get(uuid);
						Map<String, Object> one = importOne(tx, uuid, accession, groupId);
						int count = images ? CousinGenesysImages.save(tx, (Integer) one.get("germplasmId"), thumbnails.get(uuid), typeAndTag, written) : 0;
						one.put("images", count);
						imported.add(one);
						progress.done.incrementAndGet();
					}
					// The last moment to give up before the commit
					if (cancelled(jobUuid))
						throw new CancelledException();
				});
				committed = true;
			}
			catch (CancelledException e)
			{
				throw e;
			}
			catch (RuntimeException e)
			{
				Throwable cause = e.getCause() != null ? e.getCause() : e;
				if (cause instanceof CancelledException)
					throw (CancelledException) cause;
				if (cause instanceof AccessionException)
					throw new RefusedException(List.of(((AccessionException) cause).problem));
				throw e;
			}

			return imported;
		}
		finally
		{
			// The temporary files always; the images saved only when nothing was kept
			thumbnails.values().forEach(CousinGenesysImages::deleteAll);
			if (!committed)
				written.forEach(CousinGenesysImages::deleteQuietly);
		}
	}

	/**
	 * The thumbnails of the images of the accessions, FETCHES accessions at a time. An accession whose gallery can't be
	 * read gets none (the images are an extra: the import goes on).
	 */
	private static void downloadImages(List<String> uuids, String token, Progress progress, Map<String, List<CousinGenesysImages.Downloaded>> thumbnails)
	{
		ExecutorService pool = Executors.newFixedThreadPool(Math.min(FETCHES, uuids.size()));
		try
		{
			List<Future<?>> futures = new ArrayList<>();
			for (String uuid : uuids)
				futures.add(pool.submit(() -> {
					try
					{
						thumbnails.put(uuid, CousinGenesysImages.download(uuid, token));
					}
					catch (CousinGenesysPassport.GenesysException e)
					{
						thumbnails.put(uuid, List.of());
					}
					progress.done.incrementAndGet();
				}));
			for (Future<?> future : futures)
			{
				try
				{
					future.get(10, TimeUnit.MINUTES);
				}
				catch (InterruptedException e)
				{
					Thread.currentThread().interrupt();
					return;
				}
				catch (ExecutionException | TimeoutException e)
				{
					// That accession without images
				}
			}
		}
		finally
		{
			pool.shutdownNow();
		}
	}

	/** A refusal while importing (inside the transaction): rolls everything back */
	private static class AccessionException extends Exception
	{
		final Problem problem;

		AccessionException(Problem problem)
		{
			super(problem.message);
			this.problem = problem;
		}
	}

	private static Map<String, Object> importOne(DSLContext tx, String uuid, JsonObject accession, Integer groupId)
			throws AccessionException
	{
		String instcode = CousinGenesysPassport.accessionText(accession, "instituteCode").toUpperCase(Locale.ROOT);
		String genus = CousinGenesysPassport.accessionText(accession, "genus");
		String accenumb = CousinGenesysPassport.accessionText(accession, "accessionNumber");
		// No name (or a placeholder of Genesys such as "N/A"): the accession number
		String accename = CousinGenesysSearch.accessionName(CousinGenesysPassport.accessionText(accession, "accessionName"));
		if (accename == null)
			accename = accenumb;

		// The germplasm and its MCPD record (as the MCPD import names them)
		GerminatebaseRecord germplasm = tx.newRecord(GERMINATEBASE);
		germplasm.setName(accenumb);
		germplasm.setGeneralIdentifier(accenumb);
		germplasm.setDisplayName(accename);
		germplasm.setNumber(accename);
		germplasm.setEntitytypeId(1);
		germplasm.setCreatedOn(new Timestamp(System.currentTimeMillis()));
		germplasm.store();
		Integer germplasmId = germplasm.getId();

		McpdRecord mcpd = tx.newRecord(MCPD);
		mcpd.setGerminatebaseId(germplasmId);
		mcpd.setAccenumb(accenumb);
		mcpd.setGenus(genus);
		mcpd.setCreatedOn(new Timestamp(System.currentTimeMillis()));
		mcpd.store();

		try
		{
			// The passport of Genesys, the values the checks take, with INSTCODE (and the taxonomy: GENUS at least)
			Map<String, Object> extra = new LinkedHashMap<>();
			extra.put("INSTCODE", instcode);
			Map<String, Object> passport = CousinGenesysPassport.build(tx, germplasmId, accession, extra);

			@SuppressWarnings("unchecked")
			Map<String, Object> values = new LinkedHashMap<>((Map<String, Object>) passport.get("mcpd"));
			values.put("INSTCODE", instcode);
			values.put("ACCENAME", accename);
			// The taxonomy of the germplasm even without a species (the genus)
			values.putIfAbsent("SPECIES", null);
			CousinGermplasmEdit.updateMcpd(tx, germplasmId, values);

			@SuppressWarnings("unchecked")
			List<Map<String, Object>> attributes = (List<Map<String, Object>>) passport.get("attributes");
			if (attributes != null && !attributes.isEmpty())
			{
				Map<String, Object> request = new LinkedHashMap<>();
				attributes.forEach(a -> request.put((String) a.get("name"), Map.of("value", a.get("value"), "description", a.get("description"))));
				CousinGermplasmEdit.updateGenesysAttributes(tx, germplasmId, request);
			}
		}
		catch (CousinGermplasmEdit.EditException e)
		{
			throw new AccessionException(new Problem(uuid, accenumb, "invalidPassport", e.getMessage()));
		}
		catch (CousinGermplasmEdit.NotFoundException | CousinGenesysPassport.NotFoundException e)
		{
			throw new AccessionException(new Problem(uuid, accenumb, "notCreated", "The germplasm of " + accenumb + " couldn't be made."));
		}

		if (groupId != null)
			tx.insertInto(GROUPMEMBERS, GROUPMEMBERS.FOREIGN_ID, GROUPMEMBERS.GROUP_ID).values(germplasmId, groupId).execute();

		Map<String, Object> result = new LinkedHashMap<>();
		result.put("uuid", uuid);
		result.put("germplasmId", germplasmId);
		result.put("name", accenumb);
		return result;
	}

	/** The accessions from Genesys by UUID, FETCHES at a time; one that can't be fetched: GenesysException */
	private static Map<String, JsonObject> fetch(List<String> uuids, String token, Progress progress)
			throws CousinGenesysPassport.GenesysException
	{
		ExecutorService pool = Executors.newFixedThreadPool(Math.min(FETCHES, uuids.size()));
		try
		{
			Map<String, Future<JsonObject>> futures = new LinkedHashMap<>();
			for (String uuid : uuids)
				futures.put(uuid, pool.submit(() -> {
					JsonObject accession = CousinGenesysPassport.fetch(uuid, token);
					progress.done.incrementAndGet();
					return accession;
				}));
			Map<String, JsonObject> result = new LinkedHashMap<>();
			for (Map.Entry<String, Future<JsonObject>> entry : futures.entrySet())
			{
				try
				{
					result.put(entry.getKey(), entry.getValue().get(120, TimeUnit.SECONDS));
				}
				catch (ExecutionException e)
				{
					if (e.getCause() instanceof CousinGenesysPassport.GenesysException)
						throw (CousinGenesysPassport.GenesysException) e.getCause();
					throw new CousinGenesysPassport.GenesysException(502);
				}
				catch (InterruptedException e)
				{
					Thread.currentThread().interrupt();
					throw new CousinGenesysPassport.GenesysException(504);
				}
				catch (TimeoutException e)
				{
					throw new CousinGenesysPassport.GenesysException(504);
				}
			}
			return result;
		}
		finally
		{
			pool.shutdownNow();
		}
	}

	private static String triplet(String instcode, String genus, String accenumb)
	{
		return instcode.trim().toUpperCase(Locale.ROOT) + "|" + genus.trim().toUpperCase(Locale.ROOT) + "|" + CousinGenesysSearch.comparable(accenumb);
	}
}
