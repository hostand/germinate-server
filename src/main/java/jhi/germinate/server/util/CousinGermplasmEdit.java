package jhi.germinate.server.util;

import jhi.germinate.server.database.codegen.enums.*;
import jhi.germinate.server.database.codegen.tables.records.*;
import lombok.*;
import org.jooq.*;
import org.jooq.impl.DSL;

import java.math.*;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.text.*;
import java.util.*;
import java.util.stream.Collectors;

import static jhi.germinate.server.database.codegen.tables.Attributedata.ATTRIBUTEDATA;
import static jhi.germinate.server.database.codegen.tables.Attributes.ATTRIBUTES;
import static jhi.germinate.server.database.codegen.tables.Biologicalstatus.BIOLOGICALSTATUS;
import static jhi.germinate.server.database.codegen.tables.Collectingsources.COLLECTINGSOURCES;
import static jhi.germinate.server.database.codegen.tables.Countries.COUNTRIES;
import static jhi.germinate.server.database.codegen.tables.Datasets.DATASETS;
import static jhi.germinate.server.database.codegen.tables.Experiments.EXPERIMENTS;
import static jhi.germinate.server.database.codegen.tables.Germinatebase.GERMINATEBASE;
import static jhi.germinate.server.database.codegen.tables.Germplasminstitutions.GERMPLASMINSTITUTIONS;
import static jhi.germinate.server.database.codegen.tables.Institutions.INSTITUTIONS;
import static jhi.germinate.server.database.codegen.tables.Locations.LOCATIONS;
import static jhi.germinate.server.database.codegen.tables.Mcpd.MCPD;
import static jhi.germinate.server.database.codegen.tables.Mlsstatus.MLSSTATUS;
import static jhi.germinate.server.database.codegen.tables.Pedigreedefinitions.PEDIGREEDEFINITIONS;
import static jhi.germinate.server.database.codegen.tables.Pedigreenotations.PEDIGREENOTATIONS;
import static jhi.germinate.server.database.codegen.tables.Synonyms.SYNONYMS;
import static jhi.germinate.server.database.codegen.tables.Taxonomies.TAXONOMIES;

/**
 * COUSIN: direct editing of one germplasm, in place of the MCPD import in update mode the passport page used before
 * (PUT germplasm/{id}/mcpd and PUT germplasm/{id}/attribute).
 * <p>
 * The rules of the MCPD importer (McpdImporter of germinate-importer) apply to every field, checked the same way and
 * written to the same places:
 * <ul>
 * <li>ACQDATE, COLLDATE: MCPD dates, YYYYMMDD with "-" for unknown parts (or YYYY-MM-DD)</li>
 * <li>ORIGCTY: a 3-letter code of the countries table; COLLSITE needs a country</li>
 * <li>DECLATITUDE, DECLONGITUDE, ELEVATION: numbers; LATITUDE, LONGITUDE: DMS (DDMMSSH, DDDMMSSH); COORDUNCERT: an
 * integer</li>
 * <li>SAMPSTAT, COLLSRC, MLSSTAT: codes of their tables</li>
 * <li>DUPLINSTNAME: one name per DUPLSITE code; SUBTAXA needs SPECIES, SPECIES needs the genus</li>
 * <li>ACCENAME: also the germplasm number and the first synonym, OTHERNUMB: the synonyms after it</li>
 * <li>taxonomy fields: the germplasm moves to the taxonomy of these values (found or created, never changed)</li>
 * <li>location fields: the germplasm moves to the location of these values (found or created, never changed; "N/A"
 * when only the country is known)</li>
 * <li>INSTCODE, COLLCODE/COLLNAME/COLLINSTADDRESS, BREDCODE/BREDNAME, DONORCODE/DONORNAME, DUPLSITE/DUPLINSTNAME: the
 * institutions of their type (found by code or created), completed from FAO WIEWS</li>
 * <li>ANCEST: the MCPD pedigree definition; REMARKS: also the "Remarks" attribute</li>
 * </ul>
 * Unlike the import, an edit changes only what it is sent (a field left out stays as it is), an empty value clears the
 * field, and the values derived from a field are replaced, not added (the institution of a type, the MCPD pedigree, the
 * remarks, the synonyms of ACCENAME and OTHERNUMB; other synonyms and a display name of its own are kept).
 * GENUS and ACCENUMB can't be edited, nor INSTCODE here once the germplasm has one: the three identify the germplasm
 * (INSTCODE is changed with its institution, see GermplasmInstitutionResource).
 * A germplasm left without PUID gets INSTCODE:GENUS:ACCENUMB (CousinPuid).
 * <p>
 * The conservation and the EURISCO / in-situ descriptors (CousinMcpdColumns): CONSERVATION E or I; NICODE a country
 * code; ACCEURL a URL; AEGISSTAT, HISTORIC 0 or 1; POPSRC, SITEPROT, CONSACTION codes of their tables separated by ";".
 */
public class CousinGermplasmEdit
{
	/** The MCPD fields that can be edited (the columns of the MCPD template, without GENUS and ACCENUMB) */
	public static final List<String> EDITABLE = List.of("PUID", "INSTCODE", "COLLNUMB", "COLLCODE", "COLLNAME", "COLLINSTADDRESS", "COLLMISSID", "SPECIES", "SPAUTHOR", "SUBTAXA", "SUBTAUTHOR", "CROPNAME", "ACCENAME", "ACQDATE", "ORIGCTY", "COLLSITE", "DECLATITUDE", "LATITUDE", "DECLONGITUDE", "LONGITUDE", "COORDUNCERT", "COORDDATUM", "GEOREFMETH", "ELEVATION", "COLLDATE", "BREDCODE", "BREDNAME", "SAMPSTAT", "ANCEST", "COLLSRC", "DONORCODE", "DONORNAME", "DONORNUMB", "OTHERNUMB", "DUPLSITE", "DUPLINSTNAME", "STORAGE", "MLSSTAT", "REMARKS");
	/** The ones that identify the germplasm (INSTCODE: can only be set when the germplasm has none) */
	public static final List<String> LOCKED   = List.of("GENUS", "ACCENUMB", "INSTCODE");
	/** COUSIN columns and link tables (not in the jOOQ classes): CONSERVATION, CousinMcpdColumns.COLUMNS and CODE_LINKS */
	public static final List<String> EXTENDED = new ArrayList<>();

	static
	{
		EXTENDED.add("CONSERVATION");
		EXTENDED.addAll(CousinMcpdColumns.COLUMNS.keySet());
		EXTENDED.addAll(CousinMcpdColumns.CODE_LINKS.keySet());
	}

	// TEXT columns (65,535 bytes), the others are varchar(255) or numbers
	private static final Set<String> TEXT_FIELDS     = Set.of("PUID", "COLLINSTADDRESS", "ANCEST", "OTHERNUMB", "STORAGE", "REMARKS", "INSTNAME", "LIAISONNAME", "ACCEURL");
	private static final Set<String> INTEGER_FIELDS  = Set.of("COORDUNCERT", "SAMPSTAT", "COLLSRC", "MLSSTAT");
	private static final Set<String> DECIMAL_FIELDS  = Set.of("DECLATITUDE", "DECLONGITUDE", "ELEVATION");
	private static final Set<String> TAXONOMY_FIELDS = Set.of("SPECIES", "SPAUTHOR", "SUBTAXA", "SUBTAUTHOR", "CROPNAME");
	private static final Set<String> LOCATION_FIELDS = Set.of("ORIGCTY", "COLLSITE", "DECLATITUDE", "LATITUDE", "DECLONGITUDE", "LONGITUDE", "ELEVATION", "COORDUNCERT", "COORDDATUM", "GEOREFMETH");
	// Institution type -> its fields (the first: the code)
	private static final Map<GermplasminstitutionsType, List<String>> INSTITUTION_FIELDS = new LinkedHashMap<>();

	static
	{
		INSTITUTION_FIELDS.put(GermplasminstitutionsType.maintenance, List.of("INSTCODE"));
		INSTITUTION_FIELDS.put(GermplasminstitutionsType.collection, List.of("COLLCODE", "COLLNAME", "COLLINSTADDRESS"));
		INSTITUTION_FIELDS.put(GermplasminstitutionsType.breeding, List.of("BREDCODE", "BREDNAME"));
		INSTITUTION_FIELDS.put(GermplasminstitutionsType.donor, List.of("DONORCODE", "DONORNAME"));
		INSTITUTION_FIELDS.put(GermplasminstitutionsType.duplicate, List.of("DUPLSITE", "DUPLINSTNAME"));
	}

	private static final String REMARKS_ATTRIBUTE = "Remarks";
	private static final String MCPD_PEDIGREE     = "MCPD";
	private static final int    TEXT_BYTES        = 65535;
	private static final int    VARCHAR_LENGTH    = 255;

	/** A value the edit refuses: the field, the status (named as the import statuses) and the value */
	@Getter
	@Setter
	@NoArgsConstructor
	@AllArgsConstructor
	public static class EditError
	{
		private String field;
		private String status;
		private String value;
		private String message;
	}

	/** The edit was refused: nothing changed */
	public static class EditException extends Exception
	{
		@Getter
		private final List<EditError> errors;

		public EditException(List<EditError> errors)
		{
			super(errors.stream().map(EditError::getMessage).collect(Collectors.joining("; ")));
			this.errors = errors;
		}
	}

	/** The germplasm doesn't exist */
	public static class NotFoundException extends Exception
	{
	}

	// ------------------------------------------------------------------------------------------------------------------
	// MCPD
	// ------------------------------------------------------------------------------------------------------------------

	/**
	 * Changes the given MCPD fields of the germplasm (keyed by their MCPD name, case ignored; null or "" clears the field)
	 * and what derives from them, in one transaction, then completes the institutions from FAO WIEWS.
	 */
	public static void updateMcpd(DSLContext context, Integer germplasmId, Map<String, Object> request)
		throws EditException, NotFoundException
	{
		editMcpd(context, germplasmId, request, true);
	}

	/**
	 * The checks of updateMcpd only (nothing written): the errors of these values, empty when they all pass
	 */
	public static List<EditError> checkMcpd(DSLContext context, Integer germplasmId, Map<String, Object> request)
		throws NotFoundException
	{
		try
		{
			editMcpd(context, germplasmId, request, false);
			return new ArrayList<>();
		}
		catch (EditException e)
		{
			return e.getErrors();
		}
	}

	private static void editMcpd(DSLContext context, Integer germplasmId, Map<String, Object> request, boolean write)
		throws EditException, NotFoundException
	{
		GerminatebaseRecord germplasm = context.selectFrom(GERMINATEBASE).where(GERMINATEBASE.ID.eq(germplasmId)).fetchAny();
		if (germplasm == null)
			throw new NotFoundException();

		McpdRecord current = context.selectFrom(MCPD).where(MCPD.GERMINATEBASE_ID.eq(germplasmId)).fetchAny();
		TaxonomiesRecord taxonomy = germplasm.getTaxonomyId() == null ? null : context.selectFrom(TAXONOMIES).where(TAXONOMIES.ID.eq(germplasm.getTaxonomyId())).fetchAny();

		List<EditError> errors = new ArrayList<>();

		// The new values: field -> value (null: cleared)
		Map<String, String> changes = new LinkedHashMap<>();
		if (request == null || request.isEmpty())
			errors.add(new EditError(null, "GENERIC_MISSING_REQUIRED_VALUE", null, "Nothing to change."));
		else
			request.forEach((key, raw) -> {
				String field = key == null ? "" : key.trim().toUpperCase(Locale.ROOT);
				String value = clean(raw);
				if (LOCKED.contains(field))
				{
					// Allowed when it's the value it already has
					String existing = current == null ? null : clean(current.get(MCPD.field(field.toLowerCase(Locale.ROOT))));
					if (Objects.equals(field, "GENUS") && existing == null && taxonomy != null)
						existing = clean(taxonomy.getGenus());
					if (Objects.equals(field, "ACCENUMB") && existing == null)
						existing = clean(germplasm.getName());
					if (Objects.equals(field, "INSTCODE") && existing == null && value != null)
						// A germplasm without INSTCODE can get one
						changes.put(field, value.toUpperCase(Locale.ROOT));
					else if (!Objects.equals(existing == null ? null : existing.toUpperCase(Locale.ROOT), value == null ? null : value.toUpperCase(Locale.ROOT)))
						errors.add(new EditError(field, "FIELD_NOT_EDITABLE", value, field + " can't be edited."));
				}
				else if (!EDITABLE.contains(field) && !EXTENDED.contains(field))
					errors.add(new EditError(key, "GENERIC_UNKNOWN_FIELD", value, "Unknown MCPD field: " + key + "."));
				else
					changes.put(field, value);
			});

		if (!errors.isEmpty())
			throw new EditException(errors);

		// The values after the edit (current values plus changes), for the checks that involve several fields
		Map<String, String> merged = new HashMap<>();
		for (String field : EDITABLE)
			merged.put(field, current == null ? null : clean(current.get(MCPD.field(field.toLowerCase(Locale.ROOT)))));
		merged.putAll(changes);
		String genus = current != null && clean(current.getGenus()) != null ? clean(current.getGenus()) : (taxonomy == null ? null : clean(taxonomy.getGenus()));

		// Checks (the ones of the import, on the changed fields and the ones they depend on)
		Map<String, Integer> countryIds = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
		context.selectFrom(COUNTRIES).forEach(c -> countryIds.put(c.getCountryCode3(), c.getId()));
		Map<String, Object> typed = new HashMap<>();

		for (Map.Entry<String, String> change : changes.entrySet())
		{
			String field = change.getKey();
			String value = change.getValue();
			if (value == null)
				continue;

			checkLength(errors, field, value);

			switch (field)
			{
				case "ACQDATE":
				case "COLLDATE":
					if (!isMcpdDate(value))
						errors.add(new EditError(field, "GENERIC_INVALID_DATE", value, field + " has to be a MCPD date: YYYYMMDD, with \"-\" for the unknown parts."));
					break;
				case "ORIGCTY":
					if (!countryIds.containsKey(value))
						errors.add(new EditError(field, "GENERIC_INVALID_COUNTRY_CODE", value, "ORIGCTY has to be the 3-letter code of a country."));
					else
						change.setValue(value.toUpperCase(Locale.ROOT));
					break;
				case "LATITUDE":
				case "LONGITUDE":
					if (parseDms(value) == null)
						errors.add(new EditError(field, "MCPD_INVALID_DMS", value, field + " has to be in degrees, minutes and seconds (DDMMSSH or DDDMMSSH)."));
					break;
				case "SAMPSTAT":
					checkCode(context, errors, field, value, BIOLOGICALSTATUS, BIOLOGICALSTATUS.ID, "MCPD_INVALID_SAMPSTAT");
					break;
				case "COLLSRC":
					checkCode(context, errors, field, value, COLLECTINGSOURCES, COLLECTINGSOURCES.ID, "MCPD_INVALID_COLLSRC");
					break;
				case "MLSSTAT":
					checkCode(context, errors, field, value, MLSSTATUS, MLSSTATUS.ID, "MCPD_INVALID_MLSSTATUS");
					break;
				case "CONSERVATION":
					String conservation = value.toUpperCase(Locale.ROOT);
					if (!context.fetchExists(DSL.table(DSL.name("conservation")), DSL.field(DSL.name("id")).eq(conservation)))
						errors.add(new EditError(field, "GENERIC_INVALID_VALUE", value, "CONSERVATION has to be E (ex-situ) or I (in-situ)."));
					else
						change.setValue(conservation);
					break;
				case "NICODE":
					if (!countryIds.containsKey(value))
						errors.add(new EditError(field, "GENERIC_INVALID_COUNTRY_CODE", value, "NICODE has to be the 3-letter code of a country."));
					else
						change.setValue(value.toUpperCase(Locale.ROOT));
					break;
				case "LIAISONCODE":
					change.setValue(value.toUpperCase(Locale.ROOT));
					break;
				case "ACCEURL":
					if (!value.matches("(?i)^https?://[^\\s/$.?#]+\\.\\S+$"))
						errors.add(new EditError(field, "GENERIC_INVALID_URL", value, "ACCEURL has to be a URL (http:// or https://)."));
					break;
				case "AEGISSTAT":
				case "HISTORIC":
					if (!value.equals("0") && !value.equals("1"))
						errors.add(new EditError(field, "GENERIC_INVALID_NUMBER", value, field + " has to be 0 (no) or 1 (yes)."));
					else
						typed.put(field, Integer.parseInt(value));
					break;
				case "POPSRC":
				case "SITEPROT":
				case "CONSACTION":
					Table<?> codeTable = DSL.table(DSL.name(CousinMcpdColumns.CODE_LINKS.get(field)[1]));
					Field<Integer> codeId = DSL.field(DSL.name(CousinMcpdColumns.CODE_LINKS.get(field)[1], "id"), Integer.class);
					TreeSet<Integer> codes = new TreeSet<>();
					for (String part : value.split(";"))
					{
						if (part.trim().isEmpty())
							continue;
						try
						{
							int code = Integer.parseInt(part.trim());
							if (!context.fetchExists(codeTable, codeId.eq(code)))
								errors.add(new EditError(field, "MCPD_INVALID_CODE", part.trim(), field + " has to be codes of its MCPD table."));
							codes.add(code);
						}
						catch (NumberFormatException e)
						{
							errors.add(new EditError(field, "GENERIC_INVALID_NUMBER", part.trim(), field + " has to be codes of its MCPD table, separated by \";\"."));
						}
					}
					change.setValue(codes.isEmpty() ? null : codes.stream().map(String::valueOf).collect(Collectors.joining(";")));
					break;
				default:
					if (INTEGER_FIELDS.contains(field))
					{
						try
						{
							typed.put(field, Integer.parseInt(value));
						}
						catch (NumberFormatException e)
						{
							errors.add(new EditError(field, "GENERIC_INVALID_NUMBER", value, field + " has to be a whole number."));
						}
					}
					else if (DECIMAL_FIELDS.contains(field))
					{
						BigDecimal number = parseDecimal(value);
						if (number == null)
							errors.add(new EditError(field, "GENERIC_INVALID_NUMBER", value, field + " has to be a number."));
						else
							typed.put(field, number);
					}
			}
		}
		merged.putAll(changes);

		if (changes.containsKey("COLLSITE") || changes.containsKey("ORIGCTY"))
		{
			if (merged.get("COLLSITE") != null && merged.get("ORIGCTY") == null)
				errors.add(new EditError("COLLSITE", "GENERIC_MISSING_COUNTRY", merged.get("COLLSITE"), "COLLSITE needs a country of origin (ORIGCTY)."));
		}
		if (changes.containsKey("DUPLSITE") || changes.containsKey("DUPLINSTNAME"))
		{
			String codes = merged.get("DUPLSITE");
			String names = merged.get("DUPLINSTNAME");
			if (names != null && (codes == null ? "" : codes).split(";", -1).length != names.split(";", -1).length)
				errors.add(new EditError("DUPLINSTNAME", "MCPD_INVALID_DUPLINST_NAME_MAPPING", names, "DUPLINSTNAME needs one name per DUPLSITE code, separated by \";\"."));
		}
		if (changes.keySet().stream().anyMatch(TAXONOMY_FIELDS::contains))
		{
			if (merged.get("SPECIES") != null && genus == null)
				errors.add(new EditError("SPECIES", "MCPD_MISSING_FIELD", merged.get("SPECIES"), "SPECIES needs the genus (GENUS)."));
			if (merged.get("SUBTAXA") != null && merged.get("SPECIES") == null)
				errors.add(new EditError("SUBTAXA", "MCPD_MISSING_FIELD", merged.get("SUBTAXA"), "SUBTAXA needs the species (SPECIES)."));
		}

		if (!errors.isEmpty())
			throw new EditException(errors);
		if (!write)
			return;

		// The institutions of the edited types: found by code or created (before the transaction, with their WIEWS data after it)
		List<InstitutionsRecord> touchedInstitutions = new ArrayList<>();

		context.transaction(configuration -> {
			DSLContext tx = configuration.dsl();

			// 1. The MCPD record (made when the germplasm has none)
			McpdRecord mcpd = current == null ? null : tx.selectFrom(MCPD).where(MCPD.GERMINATEBASE_ID.eq(germplasmId)).fetchAny();
			if (mcpd == null)
			{
				mcpd = tx.newRecord(MCPD);
				mcpd.setGerminatebaseId(germplasmId);
				mcpd.setAccenumb(germplasm.getName());
				mcpd.setGenus(genus);
				mcpd.setCreatedOn(new Timestamp(System.currentTimeMillis()));
				mcpd.insert();
			}
			String oldAccename = clean(mcpd.getAccename());
			String oldOthernumb = clean(mcpd.getOthernumb());

			for (Map.Entry<String, String> change : changes.entrySet())
			{
				if (EXTENDED.contains(change.getKey()))
					continue;
				@SuppressWarnings("unchecked")
				Field<Object> column = (Field<Object>) MCPD.field(change.getKey().toLowerCase(Locale.ROOT));
				Object value = change.getValue() == null ? null : typed.getOrDefault(change.getKey(), change.getValue());
				mcpd.set(column, value);
			}
			mcpd.update();

			// 1b. COUSIN: conservation, EURISCO / in-situ columns and the link tables of the codes
			for (Map.Entry<String, String> change : changes.entrySet())
			{
				String field = change.getKey();
				String value = change.getValue();
				if (field.equals("CONSERVATION"))
				{
					// Cleared: back to the default, ex-situ
					tx.update(GERMINATEBASE).set(CousinMcpdColumns.CONSERVATION, value == null ? "E" : value).where(GERMINATEBASE.ID.eq(germplasmId)).execute();
				}
				else if (CousinMcpdColumns.COLUMNS.containsKey(field))
				{
					@SuppressWarnings("unchecked")
					Field<Object> column = (Field<Object>) CousinMcpdColumns.COLUMNS.get(field);
					tx.update(MCPD).set(column, value == null ? null : typed.getOrDefault(field, value)).where(MCPD.GERMINATEBASE_ID.eq(germplasmId)).execute();
				}
				else if (CousinMcpdColumns.CODE_LINKS.containsKey(field))
				{
					tx.deleteFrom(CousinMcpdColumns.linkTable(field)).where(CousinMcpdColumns.linkGermplasm(field).eq(germplasmId)).execute();
					if (value != null)
						for (String code : value.split(";"))
							tx.insertInto(CousinMcpdColumns.linkTable(field), CousinMcpdColumns.linkGermplasm(field), CousinMcpdColumns.linkCode(field))
							  .values(germplasmId, Integer.parseInt(code))
							  .execute();
				}
			}

			GerminatebaseRecord base = tx.selectFrom(GERMINATEBASE).where(GERMINATEBASE.ID.eq(germplasmId)).fetchAny();

			// 2. ACCENAME: the germplasm number, the display name when it was the accession name or number
			if (changes.containsKey("ACCENAME"))
			{
				String accename = changes.get("ACCENAME");
				String displayName = clean(base.getDisplayName());
				if (displayName == null || Objects.equals(displayName, oldAccename) || Objects.equals(displayName, clean(base.getName())))
					base.setDisplayName(accename == null ? base.getName() : accename);
				base.setNumber(accename);
			}

			// 3. Synonyms: ACCENAME and the OTHERNUMB values replace the old ones, other synonyms stay
			if (changes.containsKey("ACCENAME") || changes.containsKey("OTHERNUMB"))
				updateSynonyms(tx, germplasmId, oldAccename, oldOthernumb, merged.get("ACCENAME"), merged.get("OTHERNUMB"));

			// 4. Taxonomy
			if (genus != null && changes.keySet().stream().anyMatch(TAXONOMY_FIELDS::contains))
			{
				TaxonomiesRecord wanted = new TaxonomiesRecord();
				wanted.setGenus(genus);
				wanted.setSpecies(merged.get("SPECIES"));
				wanted.setSubtaxa(merged.get("SUBTAXA"));
				wanted.setSpeciesAuthor(merged.get("SPAUTHOR"));
				wanted.setSubtaxaAuthor(merged.get("SUBTAUTHOR"));
				wanted.setCropname(merged.get("CROPNAME"));
				base.setTaxonomyId(getOrCreateTaxonomy(tx, wanted).getId());
			}

			// 5. Location
			if (changes.keySet().stream().anyMatch(LOCATION_FIELDS::contains))
				base.setLocationId(getLocationId(tx, mcpd, countryIds));

			base.update();

			// 6. Institutions of the edited types: replaced
			for (Map.Entry<GermplasminstitutionsType, List<String>> type : INSTITUTION_FIELDS.entrySet())
			{
				if (type.getValue().stream().noneMatch(changes::containsKey))
					continue;

				tx.deleteFrom(GERMPLASMINSTITUTIONS)
				  .where(GERMPLASMINSTITUTIONS.GERMINATEBASE_ID.eq(germplasmId))
				  .and(GERMPLASMINSTITUTIONS.TYPE.eq(type.getKey()))
				  .execute();

				for (InstitutionsRecord wanted : getInstitutions(type.getKey(), merged))
				{
					InstitutionsRecord institution = getOrCreateInstitution(tx, wanted);
					tx.insertInto(GERMPLASMINSTITUTIONS, GERMPLASMINSTITUTIONS.GERMINATEBASE_ID, GERMPLASMINSTITUTIONS.INSTITUTION_ID, GERMPLASMINSTITUTIONS.TYPE)
					  .values(germplasmId, institution.getId(), type.getKey())
					  .onDuplicateKeyIgnore()
					  .execute();
					if (!StringUtils.isEmpty(institution.getCode()))
						touchedInstitutions.add(institution);
				}
			}

			// 7. ANCEST: the MCPD pedigree definition
			if (changes.containsKey("ANCEST"))
				updatePedigree(tx, germplasmId, changes.get("ANCEST"));

			// 8. REMARKS: also the "Remarks" attribute
			if (changes.containsKey("REMARKS"))
				setAttributeValue(tx, germplasmId, getOrCreateAttribute(tx, REMARKS_ATTRIBUTE), changes.get("REMARKS"));
		});

		// A germplasm left without PUID: INSTCODE:GENUS:ACCENUMB
		CousinPuid.fill(context, germplasmId);
		// When it was edited
		CousinLastUpdate.touch(context, germplasmId);

		// The institutions from FAO WIEWS (network: after the transaction; nothing changes when WIEWS doesn't know the code)
		for (InstitutionsRecord institution : touchedInstitutions)
		{
			InstitutionsRecord fresh = context.selectFrom(INSTITUTIONS).where(INSTITUTIONS.ID.eq(institution.getId())).fetchAny();
			if (fresh != null)
				CousinWiewsInstitutions.fill(context, fresh);
		}
	}

	// ------------------------------------------------------------------------------------------------------------------
	// Additional attributes
	// ------------------------------------------------------------------------------------------------------------------

	/**
	 * Sets the given additional attributes of the germplasm (keyed by attribute name, case ignored; null or "" removes
	 * the value), in one transaction. As the import: an attribute that doesn't exist is created (text, for germplasm).
	 * A value can come as { value, description }: the description is given to the attribute when it has none (it is
	 * shared by all germplasm, an existing one is kept).
	 * The value has to fit the data type of an existing attribute (numeric: a number, date: YYYY-MM-DD). "Remarks" is also
	 * the MCPD REMARKS. The names of MCPD fields (CONSERVATION, NICODE, POPSRC, ...) are refused: PUT germplasm/{id}/mcpd.
	 */
	/** The attributes the import from Genesys writes (CousinGenesysPassport.attributes): not edited. Other attributes from Genesys stay editable. */
	public static final Set<String> GENESYS_ATTRIBUTES = Set.of("GENESYS_UUID", "GENESYS_URL", "GENESYS_PDCI", "GENESYS_UPDATED");

	public static void updateAttributes(DSLContext context, Integer germplasmId, Map<String, Object> request)
		throws EditException, NotFoundException
	{
		editAttributes(context, germplasmId, request, true, false);
	}

	/** As updateAttributes, the GENESYS_* attributes taken too (only the import from Genesys and the edit with its data write them) */
	public static void updateGenesysAttributes(DSLContext context, Integer germplasmId, Map<String, Object> request)
		throws EditException, NotFoundException
	{
		editAttributes(context, germplasmId, request, true, true);
	}

	/**
	 * The checks of updateAttributes only (nothing written): the errors of these values, empty when they all pass
	 */
	public static List<EditError> checkAttributes(DSLContext context, Integer germplasmId, Map<String, Object> request)
		throws NotFoundException
	{
		try
		{
			editAttributes(context, germplasmId, request, false, true);
			return new ArrayList<>();
		}
		catch (EditException e)
		{
			return e.getErrors();
		}
	}

	private static void editAttributes(DSLContext context, Integer germplasmId, Map<String, Object> request, boolean write, boolean genesys)
		throws EditException, NotFoundException
	{
		if (!context.fetchExists(GERMINATEBASE, GERMINATEBASE.ID.eq(germplasmId)))
			throw new NotFoundException();

		List<EditError> errors = new ArrayList<>();
		if (request == null || request.isEmpty())
			errors.add(new EditError(null, "GENERIC_MISSING_REQUIRED_VALUE", null, "Nothing to change."));

		Map<String, AttributesRecord> attributes = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
		context.selectFrom(ATTRIBUTES).where(ATTRIBUTES.TARGET_TABLE.eq("germinatebase")).orderBy(ATTRIBUTES.ID.desc()).forEach(a -> attributes.put(a.getName(), a));

		Map<String, String> values = new LinkedHashMap<>();
		// Descriptions given with the values ({ value, description }): for an attribute created now or without one
		Map<String, String> descriptions = new HashMap<>();
		if (request != null)
			request.forEach((key, raw) -> {
				String name = key == null ? null : key.trim();
				// The value as it is, or { value, description }
				Object rawValue = raw instanceof Map ? ((Map<?, ?>) raw).get("value") : raw;
				String description = raw instanceof Map ? clean(((Map<?, ?>) raw).get("description")) : null;
				String value = clean(rawValue);
				if (description != null && description.length() > VARCHAR_LENGTH)
				{
					errors.add(new EditError(name, "GENERIC_VALUE_TOO_LONG", null, "An attribute description can't be longer than " + VARCHAR_LENGTH + " characters."));
					return;
				}
				if (StringUtils.isEmpty(name))
				{
					errors.add(new EditError(key, "GENERIC_MISSING_REQUIRED_VALUE", value, "An attribute needs a name."));
					return;
				}
				if (name.length() > VARCHAR_LENGTH)
				{
					errors.add(new EditError(name, "GENERIC_VALUE_TOO_LONG", null, "An attribute name can't be longer than " + VARCHAR_LENGTH + " characters."));
					return;
				}
				String upper = name.toUpperCase(Locale.ROOT);
				// COUSIN: the values brought from Genesys are not edited (only its import writes them)
				if (!genesys && GENESYS_ATTRIBUTES.contains(upper))
				{
					errors.add(new EditError(name, "FIELD_NOT_EDITABLE", value, name + " comes from Genesys and can't be edited."));
					return;
				}
				if (upper.equals(CousinLastUpdate.NAME))
				{
					errors.add(new EditError(name, "FIELD_NOT_EDITABLE", value, name + " is set by the server when the germplasm is edited."));
					return;
				}
				if (!upper.equals("REMARKS") && (EXTENDED.contains(upper) || EDITABLE.contains(upper) || LOCKED.contains(upper)))
				{
					errors.add(new EditError(name, "FIELD_IS_MCPD", value, name + " is a MCPD field: PUT germplasm/{id}/mcpd."));
					return;
				}
				if (value != null)
				{
					AttributesRecord attribute = attributes.get(name);
					AttributesDatatype type = attribute == null ? AttributesDatatype.text : attribute.getDatatype();
					if (value.getBytes(StandardCharsets.UTF_8).length > 16777215)
						errors.add(new EditError(name, "GENERIC_VALUE_TOO_LONG", null, name + " is too long."));
					else if (type == AttributesDatatype.numeric && parseDecimal(value) == null)
						errors.add(new EditError(name, "GENERIC_INVALID_NUMBER", value, name + " has to be a number."));
					else if (type == AttributesDatatype.date && !isIsoDate(value))
						errors.add(new EditError(name, "GENERIC_INVALID_DATE", value, name + " has to be a date: YYYY-MM-DD."));
					if (name.equalsIgnoreCase(REMARKS_ATTRIBUTE) && value.getBytes(StandardCharsets.UTF_8).length > TEXT_BYTES)
						errors.add(new EditError(name, "GENERIC_VALUE_TOO_LONG", null, "Remarks can't be longer than " + TEXT_BYTES + " bytes (MCPD REMARKS)."));
				}
				values.put(name, value);
				if (description != null)
					descriptions.put(name, description);
			});

		if (!errors.isEmpty())
			throw new EditException(errors);
		if (!write)
			return;

		context.transaction(configuration -> {
			DSLContext tx = configuration.dsl();
			for (Map.Entry<String, String> entry : values.entrySet())
			{
				AttributesRecord attribute = attributes.get(entry.getKey());
				if (attribute == null)
				{
					if (entry.getValue() == null)
						continue;
					attribute = getOrCreateAttribute(tx, entry.getKey());
					attributes.put(attribute.getName(), attribute);
				}
				// The description of the attribute (shared by all germplasm): set when it has none, never replaced
				String description = descriptions.get(entry.getKey());
				if (description != null && StringUtils.isEmpty(attribute.getDescription()))
				{
					tx.update(ATTRIBUTES).set(ATTRIBUTES.DESCRIPTION, description).where(ATTRIBUTES.ID.eq(attribute.getId())).execute();
					attribute.setDescription(description);
				}
				setAttributeValue(tx, germplasmId, attribute, entry.getValue());

				if (entry.getKey().equalsIgnoreCase(REMARKS_ATTRIBUTE))
					tx.update(MCPD).set(MCPD.REMARKS, entry.getValue()).where(MCPD.GERMINATEBASE_ID.eq(germplasmId)).execute();
			}
			// When it was edited
			CousinLastUpdate.touch(tx, germplasmId);
		});
	}

	// ------------------------------------------------------------------------------------------------------------------
	// Helpers
	// ------------------------------------------------------------------------------------------------------------------

	/** The text of a value, trimmed (no-break spaces and line breaks as spaces, as the import reads cells); null when empty */
	private static String clean(Object value)
	{
		if (value == null)
			return null;
		// COUSIN: numbers sent as JSON numbers come as Double (0 as 0.0): written without the useless decimals
		String result = value instanceof BigDecimal ? ((BigDecimal) value).stripTrailingZeros().toPlainString()
				: (value instanceof Double || value instanceof Float) ? BigDecimal.valueOf(((Number) value).doubleValue()).stripTrailingZeros().toPlainString()
				: value.toString();
		result = result.replace(' ', ' ').replaceAll("\\r?\\n", " ").trim();
		return result.isEmpty() ? null : result;
	}

	private static void checkLength(List<EditError> errors, String field, String value)
	{
		if (TEXT_FIELDS.contains(field))
		{
			if (value.getBytes(StandardCharsets.UTF_8).length > TEXT_BYTES)
				errors.add(new EditError(field, "GENERIC_VALUE_TOO_LONG", null, field + " can't be longer than " + TEXT_BYTES + " bytes."));
		}
		else if (!INTEGER_FIELDS.contains(field) && !DECIMAL_FIELDS.contains(field) && value.length() > VARCHAR_LENGTH)
			errors.add(new EditError(field, "GENERIC_VALUE_TOO_LONG", null, field + " can't be longer than " + VARCHAR_LENGTH + " characters."));
	}

	private static void checkCode(DSLContext context, List<EditError> errors, String field, String value, Table<?> table, Field<Integer> id, String status)
	{
		try
		{
			int code = Integer.parseInt(value);
			if (!context.fetchExists(table, id.eq(code)))
				errors.add(new EditError(field, status, value, field + " has to be one of its MCPD codes."));
		}
		catch (NumberFormatException e)
		{
			errors.add(new EditError(field, "GENERIC_INVALID_NUMBER", value, field + " has to be one of its MCPD codes."));
		}
	}

	/** As the import: a number, kept with 10 decimals */
	private static BigDecimal parseDecimal(String value)
	{
		try
		{
			double number = Double.parseDouble(value);
			if (Double.isNaN(number) || Double.isInfinite(number))
				return null;
			return new BigDecimal(number, MathContext.DECIMAL64).setScale(10, RoundingMode.HALF_UP);
		}
		catch (Exception e)
		{
			return null;
		}
	}

	private static boolean parses(String pattern, String value)
	{
		try
		{
			SimpleDateFormat format = new SimpleDateFormat(pattern);
			format.setLenient(false);
			ParsePosition position = new ParsePosition(0);
			return format.parse(value, position) != null && position.getIndex() == value.length();
		}
		catch (Exception e)
		{
			return false;
		}
	}

	private static boolean isIsoDate(String value)
	{
		return value.length() == 10 && parses("yyyy-MM-dd", value);
	}

	/** As the import: YYYY-MM-DD, or YYYYMMDD with "-" (or "0") for an unknown month or day */
	private static boolean isMcpdDate(String value)
	{
		if (value.length() == 10)
			return isIsoDate(value);
		if (value.length() != 8)
			return false;
		String digits = value.replace("-", "0");
		if (!digits.matches("\\d{8}"))
			return false;
		boolean noMonth = digits.startsWith("00", 4);
		boolean noDay = digits.startsWith("00", 6);
		if (noDay && noMonth)
			return parses("yyyy", digits.substring(0, 4));
		if (noDay)
			return parses("yyyyMM", digits.substring(0, 6));
		if (noMonth)
			return parses("yyyydd", digits.substring(0, 4) + digits.substring(6, 8));
		return parses("yyyyMMdd", digits);
	}

	/** As the import: DDMMSSH (latitude, 7 characters) or DDDMMSSH (longitude, 8), "-" for unknown minutes/seconds */
	public static BigDecimal parseDms(String value)
	{
		if (value == null || (value.length() != 7 && value.length() != 8))
			return null;
		boolean latitude = value.length() == 7;
		int degree;
		int minute = 0;
		int second = 0;
		try
		{
			degree = Integer.parseInt(latitude ? value.substring(0, 2) : value.substring(0, 3));
		}
		catch (NumberFormatException e)
		{
			return null;
		}
		try
		{
			minute = Integer.parseInt(latitude ? value.substring(2, 4) : value.substring(3, 5));
		}
		catch (NumberFormatException e)
		{
			// Unknown minutes
		}
		try
		{
			second = Integer.parseInt(latitude ? value.substring(4, 6) : value.substring(5, 7));
		}
		catch (NumberFormatException e)
		{
			// Unknown seconds
		}
		double result = degree + minute / 60d + second / 3600d;
		if (value.endsWith("S") || value.endsWith("W"))
			result = -result;
		return new BigDecimal(result, MathContext.DECIMAL64).setScale(10, RoundingMode.HALF_UP);
	}

	private static List<String> splitList(String value)
	{
		if (value == null)
			return new ArrayList<>();
		return Arrays.stream(value.split(";")).map(String::trim).filter(v -> !v.isEmpty()).collect(Collectors.toList());
	}

	private static void updateSynonyms(DSLContext tx, Integer germplasmId, String oldAccename, String oldOthernumb, String accename, String othernumb)
	{
		SynonymsRecord record = tx.selectFrom(SYNONYMS).where(SYNONYMS.SYNONYMTYPE_ID.eq(1)).and(SYNONYMS.FOREIGN_ID.eq(germplasmId)).fetchAny();

		// The synonyms that came from neither field
		List<String> others = new ArrayList<>();
		if (record != null && record.getSynonyms() != null)
		{
			List<String> derived = new ArrayList<>();
			if (oldAccename != null)
				derived.add(oldAccename);
			derived.addAll(splitList(oldOthernumb));
			for (String synonym : record.getSynonyms())
			{
				String value = clean(synonym);
				if (value == null)
					continue;
				if (derived.contains(value))
					derived.remove(value);
				else
					others.add(value);
			}
		}

		List<String> synonyms = new ArrayList<>();
		if (accename != null)
			synonyms.add(accename);
		synonyms.addAll(splitList(othernumb));
		others.stream().filter(s -> !synonyms.contains(s)).forEach(synonyms::add);

		if (synonyms.isEmpty())
		{
			if (record != null)
				record.delete();
			return;
		}
		if (record == null)
		{
			record = tx.newRecord(SYNONYMS);
			record.setForeignId(germplasmId);
			record.setSynonymtypeId(1);
			record.setCreatedOn(new Timestamp(System.currentTimeMillis()));
		}
		record.setSynonyms(synonyms.toArray(new String[0]));
		record.store();
	}

	/** As the import: the taxonomy with the same genus, species, subtaxa and authors (not the crop name), or a new one */
	private static TaxonomiesRecord getOrCreateTaxonomy(DSLContext tx, TaxonomiesRecord taxonomy)
	{
		TaxonomiesRecord result = tx.selectFrom(TAXONOMIES)
									.where(TAXONOMIES.GENUS.isNotDistinctFrom(taxonomy.getGenus()))
									// The database keeps an empty species as ""
									.and(TAXONOMIES.SPECIES.isNotDistinctFrom(taxonomy.getSpecies() == null ? "" : taxonomy.getSpecies()))
									.and(TAXONOMIES.SUBTAXA.isNotDistinctFrom(taxonomy.getSubtaxa()))
									.and(TAXONOMIES.SPECIES_AUTHOR.isNotDistinctFrom(taxonomy.getSpeciesAuthor()))
									.and(TAXONOMIES.SUBTAXA_AUTHOR.isNotDistinctFrom(taxonomy.getSubtaxaAuthor()))
									.orderBy(TAXONOMIES.ID)
									.limit(1)
									.fetchAny();
		if (result == null)
		{
			result = tx.newRecord(TAXONOMIES, taxonomy);
			if (result.getSpecies() == null)
				result.setSpecies("");
			result.store();
		}
		return result;
	}

	/**
	 * As the import: the location of the MCPD values (COLLSITE, or "N/A" with only a country), found with the same values
	 * or created. Null when there is neither a site nor a country.
	 */
	private static Integer getLocationId(DSLContext tx, McpdRecord mcpd, Map<String, Integer> countryIds)
	{
		String site = clean(mcpd.getCollsite());
		String country = clean(mcpd.getOrigcty());
		Integer countryId = country == null ? null : countryIds.get(country);

		if (site == null && countryId == null)
			return null;

		LocationsRecord location = new LocationsRecord();
		location.setSiteName(site == null ? "N/A" : site);
		location.setCountryId(countryId == null ? -1 : countryId);
		BigDecimal latitude = mcpd.getDeclatitude() != null ? mcpd.getDeclatitude() : parseDms(clean(mcpd.getLatitude()));
		BigDecimal longitude = mcpd.getDeclongitude() != null ? mcpd.getDeclongitude() : parseDms(clean(mcpd.getLongitude()));
		location.setLatitude(latitude);
		location.setLongitude(longitude);
		location.setElevation(mcpd.getElevation());
		location.setCoordinateDatum(clean(mcpd.getCoorddatum()));
		location.setCoordinateUncertainty(mcpd.getCoorduncert());
		location.setGeoreferencingMethod(clean(mcpd.getGeorefmeth()));
		location.setLocationtypeId(1);

		LocationsRecord result = tx.selectFrom(LOCATIONS)
								   .where(LOCATIONS.SITE_NAME.isNotDistinctFrom(location.getSiteName()))
								   .and(LOCATIONS.COUNTRY_ID.isNotDistinctFrom(location.getCountryId()))
								   .and(LOCATIONS.LATITUDE.isNotDistinctFrom(location.getLatitude()))
								   .and(LOCATIONS.LONGITUDE.isNotDistinctFrom(location.getLongitude()))
								   .and(LOCATIONS.ELEVATION.isNotDistinctFrom(location.getElevation()))
								   .and(LOCATIONS.COORDINATE_DATUM.isNotDistinctFrom(location.getCoordinateDatum()))
								   .and(LOCATIONS.COORDINATE_UNCERTAINTY.isNotDistinctFrom(location.getCoordinateUncertainty()))
								   .and(LOCATIONS.SITE_NAME_SHORT.isNull())
								   .and(LOCATIONS.STATE.isNull())
								   .and(LOCATIONS.REGION.isNull())
								   .orderBy(LOCATIONS.ID)
								   .limit(1)
								   .fetchAny();
		if (result == null)
		{
			result = tx.newRecord(LOCATIONS, location);
			result.store();
		}
		return result.getId();
	}

	/** As the import: the institutions of one type from the MCPD values (name "N/A" when unknown) */
	private static List<InstitutionsRecord> getInstitutions(GermplasminstitutionsType type, Map<String, String> values)
	{
		List<InstitutionsRecord> result = new ArrayList<>();
		switch (type)
		{
			case maintenance:
				if (values.get("INSTCODE") != null)
					result.add(institution(values.get("INSTCODE"), null, null));
				break;
			case collection:
				if (values.get("COLLCODE") != null || values.get("COLLNAME") != null || values.get("COLLINSTADDRESS") != null)
					result.add(institution(values.get("COLLCODE"), values.get("COLLNAME"), values.get("COLLINSTADDRESS")));
				break;
			case breeding:
				if (values.get("BREDCODE") != null || values.get("BREDNAME") != null)
					result.add(institution(values.get("BREDCODE"), values.get("BREDNAME"), null));
				break;
			case donor:
				if (values.get("DONORCODE") != null || values.get("DONORNAME") != null)
					result.add(institution(values.get("DONORCODE"), values.get("DONORNAME"), null));
				break;
			case duplicate:
				if (values.get("DUPLSITE") != null || values.get("DUPLINSTNAME") != null)
				{
					String[] codes = (values.get("DUPLSITE") == null ? "" : values.get("DUPLSITE")).split(";");
					String[] names = (values.get("DUPLINSTNAME") == null ? "" : values.get("DUPLINSTNAME")).split(";");
					for (int i = 0; i < codes.length; i++)
					{
						String code = clean(codes[i]);
						String name = i < names.length ? clean(names[i]) : null;
						if (code != null || name != null)
							result.add(institution(code, name, null));
					}
				}
				break;
		}
		return result;
	}

	private static InstitutionsRecord institution(String code, String name, String address)
	{
		InstitutionsRecord record = new InstitutionsRecord();
		record.setCode(code == null ? null : code.toUpperCase(Locale.ROOT));
		record.setName(name == null ? "N/A" : name);
		record.setAddress(address);
		return record;
	}

	/**
	 * As the import: the institution with the code (its name and address taken when given), else the one with the same
	 * name and address, else a new one
	 */
	private static InstitutionsRecord getOrCreateInstitution(DSLContext tx, InstitutionsRecord wanted)
	{
		InstitutionsRecord result = null;
		if (!StringUtils.isEmpty(wanted.getCode()))
		{
			result = tx.selectFrom(INSTITUTIONS).where(INSTITUTIONS.CODE.eq(wanted.getCode())).orderBy(INSTITUTIONS.ID).limit(1).fetchAny();
			if (result != null)
			{
				boolean changed = false;
				if (!StringUtils.isEmpty(wanted.getName()) && !Objects.equals("N/A", wanted.getName()) && !Objects.equals(result.getName(), wanted.getName()))
				{
					result.setName(wanted.getName());
					changed = true;
				}
				if (!StringUtils.isEmpty(wanted.getAddress()) && !Objects.equals("N/A", wanted.getAddress()) && !Objects.equals(result.getAddress(), wanted.getAddress()))
				{
					result.setAddress(wanted.getAddress());
					changed = true;
				}
				if (changed)
					result.store();
				return result;
			}
		}

		result = tx.selectFrom(INSTITUTIONS)
				   .where(INSTITUTIONS.CODE.isNotDistinctFrom(wanted.getCode()))
				   .and(INSTITUTIONS.NAME.isNotDistinctFrom(wanted.getName()))
				   .and(INSTITUTIONS.ADDRESS.isNotDistinctFrom(wanted.getAddress()))
				   .orderBy(INSTITUTIONS.ID)
				   .limit(1)
				   .fetchAny();
		if (result == null)
		{
			result = tx.newRecord(INSTITUTIONS, wanted);
			result.store();
		}
		return result;
	}

	/** The MCPD pedigree definition of the germplasm: replaced (removed when empty) */
	private static void updatePedigree(DSLContext tx, Integer germplasmId, String ancest)
	{
		PedigreenotationsRecord notation = tx.selectFrom(PEDIGREENOTATIONS).where(PEDIGREENOTATIONS.NAME.eq(MCPD_PEDIGREE)).fetchAny();

		if (notation != null)
			tx.deleteFrom(PEDIGREEDEFINITIONS)
			  .where(PEDIGREEDEFINITIONS.GERMINATEBASE_ID.eq(germplasmId))
			  .and(PEDIGREEDEFINITIONS.PEDIGREENOTATION_ID.eq(notation.getId()))
			  .execute();

		if (ancest == null)
			return;

		if (notation == null)
		{
			notation = tx.newRecord(PEDIGREENOTATIONS);
			notation.setName(MCPD_PEDIGREE);
			notation.store();
		}

		// As the import: the pedigree dataset "MCPD" (type 7), with its experiment
		DatasetsRecord dataset = tx.selectFrom(DATASETS).where(DATASETS.DATASETTYPE_ID.eq(7)).and(DATASETS.NAME.eq(MCPD_PEDIGREE)).fetchAny();
		if (dataset == null)
		{
			ExperimentsRecord experiment = tx.selectFrom(EXPERIMENTS).where(EXPERIMENTS.EXPERIMENT_NAME.eq(MCPD_PEDIGREE)).fetchAny();
			if (experiment == null)
			{
				experiment = tx.newRecord(EXPERIMENTS);
				experiment.setExperimentName(MCPD_PEDIGREE);
				experiment.store();
			}
			dataset = tx.newRecord(DATASETS);
			dataset.setName(MCPD_PEDIGREE);
			dataset.setDescription(MCPD_PEDIGREE);
			dataset.setDatasettypeId(7);
			dataset.setDatasetStateId(1);
			dataset.setExperimentId(experiment.getId());
			dataset.store();
		}

		PedigreedefinitionsRecord definition = tx.newRecord(PEDIGREEDEFINITIONS);
		definition.setGerminatebaseId(germplasmId);
		definition.setDefinition(ancest);
		definition.setPedigreenotationId(notation.getId());
		definition.setDatasetId(dataset.getId());
		definition.store();
	}

	/** As the import: the germplasm attribute of that name (case ignored), or a new text one */
	private static AttributesRecord getOrCreateAttribute(DSLContext tx, String name)
	{
		AttributesRecord attribute = tx.selectFrom(ATTRIBUTES)
									   .where(ATTRIBUTES.NAME.eq(name))
									   .and(ATTRIBUTES.TARGET_TABLE.eq("germinatebase"))
									   .orderBy(ATTRIBUTES.ID.desc())
									   .limit(1)
									   .fetchAny();
		if (attribute == null)
		{
			attribute = tx.newRecord(ATTRIBUTES);
			attribute.setName(name);
			if (Objects.equals(name, REMARKS_ATTRIBUTE))
				attribute.setDescription(REMARKS_ATTRIBUTE);
			attribute.setDatatype(AttributesDatatype.text);
			attribute.setTargetTable("germinatebase");
			attribute.setCreatedOn(new Timestamp(System.currentTimeMillis()));
			attribute.store();
		}
		return attribute;
	}

	/** One value of the attribute for the germplasm: the others are removed, none when the value is empty */
	private static void setAttributeValue(DSLContext tx, Integer germplasmId, AttributesRecord attribute, String value)
	{
		List<AttributedataRecord> existing = tx.selectFrom(ATTRIBUTEDATA)
											   .where(ATTRIBUTEDATA.ATTRIBUTE_ID.eq(attribute.getId()))
											   .and(ATTRIBUTEDATA.FOREIGN_ID.eq(germplasmId))
											   .orderBy(ATTRIBUTEDATA.ID)
											   .fetch();

		if (value == null)
		{
			existing.forEach(AttributedataRecord::delete);
			return;
		}

		AttributedataRecord data;
		if (existing.isEmpty())
		{
			data = tx.newRecord(ATTRIBUTEDATA);
			data.setAttributeId(attribute.getId());
			data.setForeignId(germplasmId);
			data.setCreatedOn(new Timestamp(System.currentTimeMillis()));
		}
		else
		{
			data = existing.get(0);
			existing.subList(1, existing.size()).forEach(AttributedataRecord::delete);
		}
		data.setValue(value);
		data.store();
	}
}
