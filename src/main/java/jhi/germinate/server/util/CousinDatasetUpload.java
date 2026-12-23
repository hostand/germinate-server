package jhi.germinate.server.util;

import com.google.gson.*;
import jhi.germinate.server.database.codegen.tables.records.*;
import jhi.germinate.server.database.pojo.DublinCore;
import org.jooq.*;
import org.jooq.impl.DSL;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.sql.Timestamp;
import java.text.SimpleDateFormat;
import java.util.*;

import static jhi.germinate.server.database.codegen.tables.Attributedata.ATTRIBUTEDATA;
import static jhi.germinate.server.database.codegen.tables.Attributes.ATTRIBUTES;
import static jhi.germinate.server.database.codegen.tables.Collaborators.COLLABORATORS;
import static jhi.germinate.server.database.codegen.tables.Datasetcollaborators.DATASETCOLLABORATORS;
import static jhi.germinate.server.database.codegen.tables.Datasets.DATASETS;
import static jhi.germinate.server.database.codegen.tables.Experiments.EXPERIMENTS;
import static jhi.germinate.server.database.codegen.tables.Institutions.INSTITUTIONS;
import static jhi.germinate.server.database.codegen.tables.Licensedata.LICENSEDATA;
import static jhi.germinate.server.database.codegen.tables.Licenses.LICENSES;
import static jhi.germinate.server.database.codegen.tables.Locales.LOCALES;

/**
 * COUSIN: the dataset of an upload given on the upload page (pedigree for now), not in the file: an existing dataset
 * the user can add to, or a new one (with a new experiment and license if asked) and its collaborators. Nothing is
 * stored before the import: the upload keeps it as {@link #FILE} in the folder of the job (with the uploader, from
 * Gatekeeper), the importer creates all of it in the transaction of its data.
 * <p>
 * The datasets a data curator can add to (of a type, internal): those they created, private ones they have a
 * permission on (themselves or a user group); administrators: all of them.
 * <p>
 * The metadata of a new dataset are not typed in: Title, Description and Investigation Title/Description from its
 * name and description, Rights its license, Language ENG, Publisher the uploader and their institution, Date of
 * creation the import, Format the type of the file, Type Dataset, Subject the kind of upload, Contact the uploader and
 * their e-mail, Investigation unique ID its id, Associated data file link its page, description its description,
 * version its id and date.
 */
public class CousinDatasetUpload
{
	public static final String FILE = "cousin-dataset.json";

	public static final int STATE_PUBLIC  = 1;
	public static final int STATE_PRIVATE = 2;
	public static final int STATE_HIDDEN  = 3;

	/** The role of who created the dataset (by the modal or an import): linked automatically, locked */
	public static final String ROLE_UPLOADER = "Data Submitter";

	/** The pedigree dataset of the MCPD import (its ANCEST strings): never added to by hand */
	public static final String MCPD_DATASET = "MCPD";

	// --- Given by the page ---
	public Integer            datasetId;
	public NewDataset         dataset;
	public List<Collaborator> collaborators = new ArrayList<>();
	/** The address of the page of a dataset, "{id}" where its id goes */
	public String             datasetUrl;
	/** Trials: a file of the legacy template, confirmed on the page: imported as Germinate does (dataset of its METADATA
	 * sheet, the state of the page), the dataset then named "<Title> (Legacy)" (see legacyName) */
	public boolean            legacy;
	/** Genotype (an Excel or flat text file): the type of its new markers (SNP, DArT...), see CousinGenotypeUpload */
	public String             markerType;

	// --- Added by the server ---
	public Uploader uploader;
	public boolean  admin;
	public String   format;
	public String   subject;
	public Integer  datasettypeId;

	public static class NewDataset
	{
		public String  name;
		public String  description;
		public Integer datasetStateId;
		public Integer experimentId;
		public NewExperiment experiment;
		public Integer licenseId;
		public NewLicense license;
		public String  dateStart;
		public String  dateEnd;
		// The embargo (see CousinDatasetEmbargo)
		public String  embargoStart;
		public String  embargoEnd;
	}

	public static class NewExperiment
	{
		public String name;
		public String description;
	}

	public static class NewLicense
	{
		public String              name;
		public String              description;
		public Map<String, String> data;
	}

	public static class Collaborator
	{
		public String  firstName;
		public String  lastName;
		public String  email;
		public String  phone;
		public String  externalId;
		public Integer institutionId;
		public String  institutionName;
		public String  institutionAddress;
		public Integer countryId;
		public String  role;
	}

	public static class Uploader
	{
		public Integer userId;
		public String  fullName;
		public String  email;
		public String  institution;
		public String  institutionAcronym;
		public String  institutionAddress;
	}

	public static CousinDatasetUpload parse(String json)
	{
		if (StringUtils.isEmpty(json))
			return null;
		try
		{
			return new Gson().fromJson(json, CousinDatasetUpload.class);
		}
		catch (JsonParseException e)
		{
			return null;
		}
	}

	public static CousinDatasetUpload read(File folder)
	{
		File file = new File(folder, FILE);
		if (!file.isFile())
			return null;
		try
		{
			return parse(Files.readString(file.toPath(), StandardCharsets.UTF_8));
		}
		catch (IOException e)
		{
			return null;
		}
	}

	public void write(File folder)
			throws IOException
	{
		Files.writeString(new File(folder, FILE).toPath(), new Gson().toJson(this), StandardCharsets.UTF_8);
	}

	/** The datasets of a type the user can add to (see the class) */
	public static Condition appendable(int datasettypeId, Integer userId, boolean admin)
	{
		Condition condition = DATASETS.DATASETTYPE_ID.eq(datasettypeId);
		if (datasettypeId == 7)
			condition = condition.and(DATASETS.NAME.ne(MCPD_DATASET));
		return condition.and(editableBy(userId, admin));
	}

	/**
	 * The internal datasets a user can add to (data, collaborators): administrators all of them; the others those they
	 * created and the private ones (state in force, see CousinDatasetEmbargo) they or one of their user groups were
	 * given a permission on.
	 */
	public static Condition editableBy(Integer userId, boolean admin)
	{
		Condition condition = DATASETS.IS_EXTERNAL.isNull().or(DATASETS.IS_EXTERNAL.eq(false));
		if (admin)
			return condition;
		if (userId == null)
			return DSL.falseCondition();

		Condition permission = DSL.exists(DSL.selectOne().from(DSL.table(DSL.name("datasetpermissions")).as("dp"))
											 .where(DSL.field(DSL.name("dp", "dataset_id")).eq(DATASETS.ID))
											 .and(DSL.field(DSL.name("dp", "user_id")).eq(userId)
													 .or(DSL.field(DSL.name("dp", "group_id")).in(
														 DSL.select(DSL.field(DSL.name("ugm", "usergroup_id"), Integer.class))
															.from(DSL.table(DSL.name("usergroupmembers")).as("ugm"))
															.where(DSL.field(DSL.name("ugm", "user_id")).eq(userId))))));

		return condition.and(DATASETS.CREATED_BY.eq(userId).or(CousinDatasetEmbargo.stateInForce().eq(STATE_PRIVATE).and(permission)));
	}

	/** The name of a dataset of a legacy file: "<title> (Legacy)", the next ones "<title> 1 (Legacy)", "<title> 2 (Legacy)"... the first
	 * not taken (case ignored, any type) */
	public static String legacyName(DSLContext context, String title)
	{
		String base = StringUtils.isEmpty(title) ? "Dataset" : title.trim();
		String name = base + " (Legacy)";
		for (int i = 1; nameExists(context, name); i++)
			name = base + " " + i + " (Legacy)";
		return name;
	}

	/** A dataset with this name (case ignored), of any type */
	public static boolean nameExists(DSLContext context, String name)
	{
		return !StringUtils.isEmpty(name) && context.fetchExists(DATASETS, DSL.lower(DSL.trim(DATASETS.NAME)).eq(name.trim().toLowerCase(Locale.ROOT)));
	}

	/** The problems of what the page gave (none: an empty list), the database as it is now */
	public List<String> problems(DSLContext context)
	{
		List<String> result = new ArrayList<>();

		if (datasetId != null)
		{
			if (!context.fetchExists(DATASETS, DATASETS.ID.eq(datasetId).and(appendable(datasettypeId, uploader == null ? null : uploader.userId, admin))))
				result.add("Dataset " + datasetId + " not found or not one you can add to.");
		}
		else if (dataset == null)
		{
			result.add("No dataset given: choose one or add a new one.");
		}
		else
		{
			if (StringUtils.isEmpty(dataset.name))
				result.add("The new dataset has no name.");
			else if (nameExists(context, dataset.name))
				result.add("A dataset named \"" + dataset.name.trim() + "\" already exists.");
			if (StringUtils.isEmpty(dataset.description))
				result.add("The new dataset has no description.");
			if (dataset.datasetStateId == null || dataset.datasetStateId < STATE_PUBLIC || dataset.datasetStateId > STATE_HIDDEN)
				result.add("The new dataset has no state.");
			if (dataset.experiment != null)
			{
				if (StringUtils.isEmpty(dataset.experiment.name))
					result.add("The new experiment has no name.");
			}
			else if (dataset.experimentId == null || !context.fetchExists(EXPERIMENTS, EXPERIMENTS.ID.eq(dataset.experimentId)))
				result.add("The experiment of the new dataset is missing.");
			if (dataset.license != null)
			{
				if (StringUtils.isEmpty(dataset.license.name))
					result.add("The new license has no name.");
			}
			else if (dataset.licenseId != null && !context.fetchExists(LICENSES, LICENSES.ID.eq(dataset.licenseId)))
				result.add("License " + dataset.licenseId + " not found.");
			if (!validDate(dataset.dateStart) || !validDate(dataset.dateEnd))
				result.add("A date of the new dataset is not YYYY-MM-DD.");
			String embargoProblem = CousinDatasetEmbargo.problem(dataset.embargoStart, dataset.embargoEnd, null, null);
			if (embargoProblem != null)
				result.add(embargoProblem);
		}

		if (collaborators != null)
		{
			int index = 1;
			for (Collaborator c : collaborators)
			{
				if (c == null)
					continue;
				if (StringUtils.isEmpty(c.firstName) || StringUtils.isEmpty(c.lastName))
					result.add("Collaborator " + index + ": first and last name are required.");
				if (StringUtils.isEmpty(c.role))
					result.add("Collaborator " + index + ": the role is required.");
				else if (jhi.germinate.server.resource.datasets.CousinDatasetCollaboratorResource.isLocked(c.role))
					result.add("Collaborator " + index + ": the role " + ROLE_UPLOADER + " is reserved (given automatically).");
				else if (jhi.germinate.server.resource.datasets.CousinDatasetCollaboratorResource.isNotAllowed(c.role))
					result.add("Collaborator " + index + ": " + jhi.germinate.server.resource.datasets.CousinDatasetCollaboratorResource.NOT_ALLOWED_MESSAGE);
				if (c.institutionId != null && !context.fetchExists(INSTITUTIONS, INSTITUTIONS.ID.eq(c.institutionId)))
					result.add("Collaborator " + index + ": institution " + c.institutionId + " not found.");
				index++;
			}
		}

		return result;
	}

	private static boolean validDate(String value)
	{
		return StringUtils.isEmpty(value) || value.matches("\\d{4}-\\d{2}-\\d{2}");
	}

	/**
	 * The dataset of the upload, in the transaction of the import: the existing one, or the new one with its experiment,
	 * license and metadata; then its collaborators (the uploader first). Returns its id.
	 */
	public Integer apply(DSLContext context)
	{
		Timestamp now = new Timestamp(System.currentTimeMillis());
		Integer id = datasetId;

		if (id == null)
		{
			Integer experimentId = dataset.experimentId;
			if (dataset.experiment != null)
			{
				ExperimentsRecord e = context.newRecord(EXPERIMENTS);
				e.setExperimentName(dataset.experiment.name.trim());
				e.setDescription(StringUtils.isEmpty(dataset.experiment.description) ? null : dataset.experiment.description.trim());
				e.setUserId(uploader == null ? null : uploader.userId);
				e.setCreatedOn(now);
				e.setUpdatedOn(now);
				e.store();
				experimentId = e.getId();
			}

			Integer licenseId = dataset.licenseId;
			String licenseName = null;
			if (dataset.license != null)
			{
				LicensesRecord l = context.newRecord(LICENSES);
				l.setName(dataset.license.name.trim());
				l.setDescription(StringUtils.isEmpty(dataset.license.description) ? null : dataset.license.description.trim());
				l.setCreatedOn(now);
				l.setUpdatedOn(now);
				l.store();
				licenseId = l.getId();
				licenseName = l.getName();

				if (dataset.license.data != null)
				{
					for (Map.Entry<String, String> entry : dataset.license.data.entrySet())
					{
						if (StringUtils.isEmpty(entry.getKey()) || StringUtils.isEmpty(entry.getValue()))
							continue;
						LocalesRecord lo = context.selectFrom(LOCALES).where(LOCALES.NAME.eq(entry.getKey())).fetchAny();
						if (lo == null)
						{
							lo = context.newRecord(LOCALES);
							lo.setName(entry.getKey());
							lo.setDescription(entry.getKey());
							lo.setCreatedOn(now);
							lo.setUpdatedOn(now);
							lo.store();
						}
						LicensedataRecord ld = context.newRecord(LICENSEDATA);
						ld.setLicenseId(licenseId);
						ld.setLocaleId(lo.getId());
						ld.setContent(entry.getValue());
						ld.setCreatedOn(now);
						ld.setUpdatedOn(now);
						ld.store();
					}
				}
			}
			else if (licenseId != null)
			{
				licenseName = context.select(LICENSES.NAME).from(LICENSES).where(LICENSES.ID.eq(licenseId)).fetchOne(LICENSES.NAME);
			}

			String date = new SimpleDateFormat("yyyy-MM-dd").format(now);
			String name = dataset.name.trim();
			String description = dataset.description.trim();
			String uploaderName = uploader == null ? null : uploader.fullName;
			String institution = uploader == null ? null : uploader.institution;

			DublinCore dc = new DublinCore();
			dc.setTitle(new String[]{name});
			dc.setDescription(new String[]{description});
			dc.setRights(new String[]{licenseName});
			dc.setLanguage(new String[]{"ENG"});
			dc.setPublisher(new String[]{join(" - ", uploaderName, institution)});
			dc.setDate(new String[]{date});
			dc.setFormat(new String[]{format});
			dc.setType(new String[]{"Dataset"});
			dc.setSubject(new String[]{subject});

			DatasetsRecord d = context.newRecord(DATASETS);
			d.setExperimentId(experimentId);
			d.setDatasettypeId(datasettypeId);
			d.setName(name);
			d.setDescription(description);
			d.setDatasetStateId(dataset.datasetStateId);
			d.setLicenseId(licenseId);
			d.setIsExternal(false);
			d.setCreatedBy(uploader == null || uploader.userId == null || uploader.userId == -1000 ? null : uploader.userId);
			d.setContact(uploader == null ? null : (StringUtils.isEmpty(uploader.email) ? uploaderName : join(" ", uploaderName, "(" + uploader.email + ")")));
			d.setDublinCore(dc);
			if (!StringUtils.isEmpty(dataset.dateStart))
				d.setDateStart(java.sql.Date.valueOf(dataset.dateStart));
			if (!StringUtils.isEmpty(dataset.dateEnd))
				d.setDateEnd(java.sql.Date.valueOf(dataset.dateEnd));
			d.setCreatedOn(now);
			d.store();
			id = d.getId();
			CousinDatasetEmbargo.write(context, id, dataset.embargoStart, dataset.embargoEnd, false);

			attribute(context, id, "Investigation Title", name, now);
			attribute(context, id, "Investigation Description", description, now);
			attribute(context, id, "Investigation Unique ID", Integer.toString(id), now);
			if (!StringUtils.isEmpty(datasetUrl))
				attribute(context, id, "Associated data file link", datasetUrl.replace("{id}", Integer.toString(id)), now);
			attribute(context, id, "Associated data file description", description, now);
			attribute(context, id, "Associated data file version", id + "_" + date, now);
		}

		// The uploader first, then those of the page
		linkSubmitter(context, id, uploader, now);
		if (collaborators != null)
		{
			for (Collaborator c : collaborators)
			{
				if (c != null && !Objects.equals(c.role, ROLE_UPLOADER))
					collaborator(context, id, c, now, null);
			}
		}

		return id;
	}

	/**
	 * Who created the dataset linked as Data Submitter (its data from Gatekeeper), unless the dataset has one already
	 * (Data Submitter, or Data Uploader of before)
	 */
	public static void linkSubmitter(DSLContext context, int datasetId, Uploader uploader, Timestamp now)
	{
		linkSubmitter(context, datasetId, uploader, now, false);
	}

	/**
	 * The Data Submitter of a dataset from the Gatekeeper data of its creator. renew: the link there is (if any) made again,
	 * so its person and institution are always those of Gatekeeper (on every edit of the dataset), whatever was stored.
	 */
	public static void linkSubmitter(DSLContext context, int datasetId, Uploader uploader, Timestamp now, boolean renew)
	{
		if (uploader == null || StringUtils.isEmpty(uploader.fullName))
			return;
		if (renew)
		{
			for (org.jooq.Record r : context.fetch("SELECT `id`, `collaborator_roles` FROM `datasetcollaborators` WHERE `dataset_id` = ?", datasetId))
			{
				if (jhi.germinate.server.resource.datasets.CousinDatasetCollaboratorResource.isLocked(r.get(1, String.class)))
					context.execute("DELETE FROM `datasetcollaborators` WHERE `id` = ?", r.get(0, Integer.class));
			}
		}
		boolean has = context.fetch("SELECT `collaborator_roles` FROM `datasetcollaborators` WHERE `dataset_id` = ?", datasetId)
							 .getValues(0, String.class).stream()
							 .anyMatch(jhi.germinate.server.resource.datasets.CousinDatasetCollaboratorResource::isLocked);
		if (has)
			return;
		Collaborator me = new Collaborator();
		String full = uploader.fullName.trim();
		int space = full.lastIndexOf(' ');
		me.firstName = space > 0 ? full.substring(0, space) : full;
		me.lastName = space > 0 ? full.substring(space + 1) : "";
		me.email = uploader.email;
		me.institutionName = uploader.institution;
		me.institutionAddress = uploader.institutionAddress;
		me.role = ROLE_UPLOADER;
		collaborator(context, datasetId, me, now, uploader.institutionAcronym);
	}

	/**
	 * The reserved roles (Data Submitter, Data Uploader) taken from the people of a dataset who are not its submitter
	 * (e.g. typed in the COLLABORATORS sheet of an old template): the other roles of the link kept, the link removed when
	 * none is left. The submitter: the person with the e-mail given.
	 */
	public static void stripReservedRoles(DSLContext context, int datasetId, String submitterEmail)
	{
		String keep = StringUtils.isEmpty(submitterEmail) ? null : submitterEmail.trim().toLowerCase(Locale.ROOT);
		for (org.jooq.Record r : context.fetch("SELECT dc.`id`, dc.`collaborator_roles`, LOWER(c.`email`) AS `email` FROM `datasetcollaborators` dc LEFT JOIN `collaborators` c ON c.`id` = dc.`collaborator_id` WHERE dc.`dataset_id` = ?", datasetId))
		{
			String roles = r.get(1, String.class);
			boolean submitter = keep != null && keep.equals(r.get(2, String.class));
			boolean stripLocked = !submitter && jhi.germinate.server.resource.datasets.CousinDatasetCollaboratorResource.isLocked(roles);
			boolean stripNotAllowed = jhi.germinate.server.resource.datasets.CousinDatasetCollaboratorResource.isNotAllowed(roles);
			if (!stripLocked && !stripNotAllowed)
				continue;
			// The account types (Admin, User...) never roles; the reserved one for the submitter only
			String others = Arrays.stream(roles.split(";")).map(String::trim)
								  .filter(role -> !role.isEmpty()
									  && !jhi.germinate.server.resource.datasets.CousinDatasetCollaboratorResource.isNotAllowed(role)
									  && (!stripLocked || !jhi.germinate.server.resource.datasets.CousinDatasetCollaboratorResource.isLocked(role)))
								  .collect(java.util.stream.Collectors.joining("; "));
			if (others.isEmpty())
				context.execute("DELETE FROM `datasetcollaborators` WHERE `id` = ?", r.get(0, Integer.class));
			else
				context.execute("UPDATE `datasetcollaborators` SET `collaborator_roles` = ? WHERE `id` = ?", others, r.get(0, Integer.class));
		}
	}

	private static String join(String separator, String... values)
	{
		StringJoiner joiner = new StringJoiner(separator);
		for (String v : values)
		{
			if (!StringUtils.isEmpty(v))
				joiner.add(v.trim());
		}
		return joiner.length() == 0 ? null : joiner.toString();
	}

	private static void attribute(DSLContext context, Integer datasetId, String name, String value, Timestamp now)
	{
		if (StringUtils.isEmpty(value))
			return;
		AttributesRecord a = context.selectFrom(ATTRIBUTES).where(ATTRIBUTES.TARGET_TABLE.eq("datasets")).and(ATTRIBUTES.NAME.eq(name)).fetchAny();
		if (a == null)
		{
			a = context.newRecord(ATTRIBUTES);
			a.setName(name);
			a.setDescription(name);
			a.setDatatype(jhi.germinate.server.database.codegen.enums.AttributesDatatype.text);
			a.setTargetTable("datasets");
			a.setCreatedOn(now);
			a.store();
		}
		AttributedataRecord ad = context.newRecord(ATTRIBUTEDATA);
		ad.setAttributeId(a.getId());
		ad.setForeignId(datasetId);
		ad.setValue(value);
		ad.setCreatedOn(now);
		ad.store();
	}

	/** A collaborator (found by e-mail, else by name and institution; else created) linked to the dataset with a role */
	public static void collaborator(DSLContext context, Integer datasetId, Collaborator c, Timestamp now, String acronym)
	{
		Integer institutionId = institution(context, c, now, acronym);
		CollaboratorsRecord collaborator = findOrCreate(context, c, institutionId, now);
		linkRole(context, datasetId, collaborator.getId(), c.role.trim(), now);
	}

	/** The institution of a collaborator: the one chosen, else found by name (or acronym), else created; null without */
	public static Integer institution(DSLContext context, Collaborator c, Timestamp now, String acronym)
	{
		Integer institutionId = c.institutionId;
		if (institutionId == null && !StringUtils.isEmpty(c.institutionName))
		{
			String name = c.institutionName.trim();
			InstitutionsRecord institution = matchInstitution(context, name, acronym);
			if (institution == null)
			{
				institution = context.newRecord(INSTITUTIONS);
				institution.setName(name);
				institution.setAcronym(StringUtils.isEmpty(acronym) ? null : acronym.trim());
				institution.setAddress(StringUtils.isEmpty(c.institutionAddress) ? null : c.institutionAddress.trim());
				institution.setCountryId(c.countryId);
				institution.setCreatedOn(now);
				institution.store();
			}
			institutionId = institution.getId();
		}
		return institutionId;
	}

	/**
	 * The institution of a person (the Gatekeeper one of a user, or one typed): with this name, else with this acronym.
	 * Never one of the passport data (with a code: INSTCODE, DONORCODE... or linked to germplasm), e.g. "Genebank, Leibniz
	 * Institute..." IPK DEU146. Among several: one already of a collaborator first, then the oldest. None: null (created).
	 */
	public static InstitutionsRecord matchInstitution(DSLContext context, String name, String acronym)
	{
		Condition byName = StringUtils.isEmpty(name) ? DSL.falseCondition() : DSL.lower(DSL.trim(INSTITUTIONS.NAME)).eq(name.trim().toLowerCase(Locale.ROOT));
		Condition byAcronym = StringUtils.isEmpty(acronym) ? DSL.falseCondition() : DSL.lower(DSL.trim(INSTITUTIONS.ACRONYM)).eq(acronym.trim().toLowerCase(Locale.ROOT));
		Condition notPassport = DSL.nullif(DSL.trim(INSTITUTIONS.CODE), "").isNull()
								   .and(DSL.notExists(DSL.selectOne().from(DSL.table(DSL.name("germplasminstitutions"))).where(DSL.field(DSL.name("germplasminstitutions", "institution_id")).eq(INSTITUTIONS.ID))));
		return context.selectFrom(INSTITUTIONS)
					  .where(byName.or(byAcronym))
					  .and(notPassport)
					  .orderBy(DSL.when(byName, 0).otherwise(1),
						  DSL.when(DSL.exists(DSL.selectOne().from(COLLABORATORS).where(COLLABORATORS.INSTITUTION_ID.eq(INSTITUTIONS.ID))), 0).otherwise(1),
						  INSTITUTIONS.ID)
					  .limit(1)
					  .fetchAny();
	}

	/** The person of a collaborator: found by e-mail, else by name and institution (without e-mail); else created */
	public static CollaboratorsRecord findOrCreate(DSLContext context, Collaborator c, Integer institutionId, Timestamp now)
	{
		String email = StringUtils.isEmpty(c.email) ? null : c.email.trim();
		CollaboratorsRecord collaborator = null;
		if (email != null)
		{
			// The person with this e-mail at this institution first, else the one with this e-mail
			collaborator = context.selectFrom(COLLABORATORS).where(DSL.lower(COLLABORATORS.EMAIL).eq(email.toLowerCase(Locale.ROOT)))
								  .orderBy(DSL.when(COLLABORATORS.INSTITUTION_ID.isNotDistinctFrom(institutionId), 0).otherwise(1), COLLABORATORS.ID)
								  .limit(1).fetchAny();
			// Found at another institution (e.g. the uploader, whose institution comes from Gatekeeper): moved to this one
			// when the person is in nothing else; else a new person for this one (the others keep the institution they had)
			if (collaborator != null && institutionId != null && !Objects.equals(collaborator.getInstitutionId(), institutionId))
			{
				boolean usedElsewhere = context.fetchExists(DATASETCOLLABORATORS, DATASETCOLLABORATORS.COLLABORATOR_ID.eq(collaborator.getId()))
										|| context.fetchExists(DSL.table(DSL.name("projectcollaborators")), DSL.field(DSL.name("collaborator_id")).eq(collaborator.getId()));
				if (usedElsewhere)
				{
					collaborator = null;
				}
				else
				{
					collaborator.setInstitutionId(institutionId);
					collaborator.store();
				}
			}
		}
		if (collaborator == null)
		{
			collaborator = context.selectFrom(COLLABORATORS)
								  .where(DSL.lower(COLLABORATORS.FIRST_NAME).eq(c.firstName.trim().toLowerCase(Locale.ROOT)))
								  .and(DSL.lower(COLLABORATORS.LAST_NAME).eq(c.lastName.trim().toLowerCase(Locale.ROOT)))
								  .and(COLLABORATORS.INSTITUTION_ID.isNotDistinctFrom(institutionId))
								  .and(email == null ? DSL.trueCondition() : COLLABORATORS.EMAIL.isNull())
								  .orderBy(COLLABORATORS.ID).limit(1).fetchAny();
		}
		if (collaborator == null)
		{
			collaborator = context.newRecord(COLLABORATORS);
			collaborator.setFirstName(c.firstName.trim());
			collaborator.setLastName(c.lastName.trim());
			collaborator.setEmail(email);
			collaborator.setPhone(StringUtils.isEmpty(c.phone) ? null : c.phone.trim());
			collaborator.setExternalId(StringUtils.isEmpty(c.externalId) ? null : c.externalId.trim());
			collaborator.setInstitutionId(institutionId);
			collaborator.setCreatedOn(now);
			collaborator.store();
		}
		return collaborator;
	}

	/** A collaborator linked to the dataset with a role (once) */
	public static void linkRole(DSLContext context, Integer datasetId, Integer collaboratorId, String role, Timestamp now)
	{
		if (!context.fetchExists(DATASETCOLLABORATORS, DATASETCOLLABORATORS.DATASET_ID.eq(datasetId)
																						.and(DATASETCOLLABORATORS.COLLABORATOR_ID.eq(collaboratorId))
																						.and(DATASETCOLLABORATORS.COLLABORATOR_ROLES.eq(role))))
		{
			DatasetcollaboratorsRecord link = context.newRecord(DATASETCOLLABORATORS);
			link.setDatasetId(datasetId);
			link.setCollaboratorId(collaboratorId);
			link.setCollaboratorRoles(role);
			link.setCreatedOn(now);
			link.store();
		}
	}
}
