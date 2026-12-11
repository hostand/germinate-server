package jhi.germinate.server.util.importer;

import jhi.germinate.server.Database;
import jhi.germinate.server.database.codegen.tables.records.GroupsRecord;
import jhi.germinate.server.database.pojo.ImportStatus;
import jhi.germinate.server.util.StringUtils;
import org.dhatim.fastexcel.reader.*;
import org.dhatim.fastexcel.reader.Row;
import org.dhatim.fastexcel.reader.Sheet;
import org.jooq.DSLContext;
import org.jooq.InsertValuesStep2;
import org.jooq.impl.DSL;

import java.io.File;
import java.sql.*;
import java.util.*;

import static jhi.germinate.server.database.codegen.tables.Germinatebase.GERMINATEBASE;
import static jhi.germinate.server.database.codegen.tables.Groupmembers.GROUPMEMBERS;
import static jhi.germinate.server.database.codegen.tables.Groups.GROUPS;
import static jhi.germinate.server.database.codegen.tables.Grouptypes.GROUPTYPES;
import static jhi.germinate.server.database.codegen.tables.Locations.LOCATIONS;
import static jhi.germinate.server.database.codegen.tables.Markers.MARKERS;

/**
 * COUSIN: the import of groups (replaces GroupImporter of Germinate).
 * <p>
 * The template (CousinGroupTemplateResource): GROUPS, the new groups (Name, Type: Germplasm, Marker or Location,
 * Description, Visibility: Public or Private); MEMBERS, a row per member (Group, Item). A group of MEMBERS is a new one
 * of GROUPS or an existing one the user can add to: a public one (any data curator), their own, any (administrators).
 * Members already in a group are left out; none is removed. The items: germplasm by name or unique display name,
 * markers by name, locations by name or short name (case ignored for markers and locations).
 * <p>
 * The template of Germinate (sheets GERMPLASM, MARKERS, LOCATIONS: row 1 the descriptions, row 2 public/private, row 3
 * the names, then an item per row and an "x" in the column of each of its groups) still works: it creates new groups.
 * <p>
 * Everything is stored in one transaction: nothing while a row has an error.
 */
public class CousinGroupImporter extends AbstractExcelImporter
{
	/** The file in the folder of the job when the import is made by an administrator (DataImportRunner) */
	public static final String ADMIN_MARKER = "cousin-admin";

	private static final int BATCH = 5000;

	private enum Kind
	{
		GERMPLASM("germinatebase", "Germplasm", "GERMPLASM"),
		MARKER("markers", "Marker", "MARKERS"),
		LOCATION("locations", "Location", "LOCATIONS");

		final String table;
		final String label;
		final String legacySheet;

		Kind(String table, String label, String legacySheet)
		{
			this.table = table;
			this.label = label;
			this.legacySheet = legacySheet;
		}

		static Kind of(String value)
		{
			if (StringUtils.isEmpty(value))
				return null;
			String v = value.trim();
			for (Kind kind : values())
			{
				if (v.equalsIgnoreCase(kind.label) || v.equalsIgnoreCase(kind.label + "s") || v.equalsIgnoreCase(kind.table))
					return kind;
			}
			return null;
		}

		static Kind ofTable(String table)
		{
			for (Kind kind : values())
			{
				if (Objects.equals(kind.table, table))
					return kind;
			}
			return null;
		}
	}

	private static class NewGroup
	{
		String  name;
		Kind    kind;
		String  description;
		boolean visible;
		Integer id;
	}

	private static class ExistingGroup
	{
		Integer id;
		String  name;
		Kind    kind;
		boolean visible;
		Integer createdBy;
	}

	private static class Member
	{
		NewGroup      newGroup;
		ExistingGroup existing;
		Integer       foreignId;
	}

	private final Map<Kind, Integer>               groupTypeIds = new EnumMap<>(Kind.class);
	private final List<ExistingGroup>              existingGroups = new ArrayList<>();
	private final Map<Kind, Map<String, Set<Integer>>> itemsByName = new EnumMap<>(Kind.class);
	private final Map<String, Set<Integer>>        germplasmByDisplay = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);

	private final List<NewGroup> newGroups = new ArrayList<>();
	private final List<Member>   members   = new ArrayList<>();

	private boolean admin;
	private Integer userId;

	public CousinGroupImporter(Integer importJobId)
	{
		super(importJobId);
	}

	@Override
	protected void prepare()
	{
		userId = jobDetails.getUserId();
		File input = getInputFile();
		admin = input != null && new File(input.getParentFile(), ADMIN_MARKER).exists();

		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);
			context.selectFrom(GROUPTYPES).forEach(t -> {
				Kind kind = Kind.ofTable(t.getTargetTable());
				if (kind != null)
					groupTypeIds.put(kind, t.getId());
			});
			context.select(GROUPS.ID, GROUPS.NAME, GROUPS.VISIBILITY, GROUPS.CREATED_BY, GROUPTYPES.TARGET_TABLE)
				   .from(GROUPS)
				   .leftJoin(GROUPTYPES).on(GROUPTYPES.ID.eq(GROUPS.GROUPTYPE_ID))
				   .forEach(r -> {
					   ExistingGroup g = new ExistingGroup();
					   g.id = r.get(GROUPS.ID);
					   g.name = r.get(GROUPS.NAME);
					   g.kind = Kind.ofTable(r.get(GROUPTYPES.TARGET_TABLE));
					   g.visible = Boolean.TRUE.equals(r.get(GROUPS.VISIBILITY));
					   g.createdBy = r.get(GROUPS.CREATED_BY);
					   if (g.name != null && g.kind != null)
						   existingGroups.add(g);
				   });
		}
		catch (SQLException e)
		{
			e.printStackTrace();
			addImportResult(ImportStatus.GENERIC_IO_ERROR, -1, e.getMessage());
		}
	}

	/** The items of a kind by name (loaded when first needed: markers can be many) */
	private Map<String, Set<Integer>> items(Kind kind)
	{
		return itemsByName.computeIfAbsent(kind, k -> {
			Map<String, Set<Integer>> map = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
			try (Connection conn = Database.getConnection())
			{
				DSLContext context = Database.getContext(conn);
				switch (k)
				{
					case GERMPLASM -> context.select(GERMINATEBASE.ID, GERMINATEBASE.NAME, GERMINATEBASE.DISPLAY_NAME).from(GERMINATEBASE).forEach(r -> {
						add(map, r.value2(), r.value1());
						add(germplasmByDisplay, r.value3(), r.value1());
					});
					case MARKER -> context.select(MARKERS.ID, MARKERS.MARKER_NAME).from(MARKERS).forEach(r -> add(map, r.value2(), r.value1()));
					case LOCATION ->
					{
						Map<String, Set<Integer>> shortNames = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
						context.select(LOCATIONS.ID, LOCATIONS.SITE_NAME, LOCATIONS.SITE_NAME_SHORT).from(LOCATIONS).forEach(r -> {
							add(map, r.value2(), r.value1());
							add(shortNames, r.value3(), r.value1());
						});
						// A short name never hides the name of another location
						shortNames.forEach(map::putIfAbsent);
					}
				}
			}
			catch (SQLException e)
			{
				e.printStackTrace();
				addImportResult(ImportStatus.GENERIC_IO_ERROR, -1, e.getMessage());
			}
			return map;
		});
	}

	private static void add(Map<String, Set<Integer>> map, String name, Integer id)
	{
		if (!StringUtils.isEmpty(name))
			map.computeIfAbsent(name.trim(), n -> new HashSet<>()).add(id);
	}

	/** Whether the user can add members to an existing group: public (data curators), their own, any (administrators) */
	private boolean canAddTo(ExistingGroup group)
	{
		return admin || group.visible || (userId != null && Objects.equals(group.createdBy, userId));
	}

	/** Whether the user sees an existing group: public, their own, any (administrators) */
	private boolean sees(ExistingGroup group)
	{
		return canAddTo(group);
	}

	@Override
	protected void checkFile(ReadableWorkbook wb)
	{
		read(wb);
	}

	@Override
	protected void importFile(ReadableWorkbook wb)
	{
		// Read again: the import may run in another process than the check
		newGroups.clear();
		members.clear();
		read(wb);
		if (hasImportError())
			return;

		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);
			context.transaction(configuration -> {
				DSLContext tx = DSL.using(configuration);

				for (NewGroup group : newGroups)
				{
					GroupsRecord record = tx.newRecord(GROUPS);
					record.setName(group.name);
					record.setDescription(group.description);
					record.setGrouptypeId(groupTypeIds.get(group.kind));
					record.setCreatedBy(userId);
					record.setVisibility(group.visible);
					record.setCreatedOn(new Timestamp(System.currentTimeMillis()));
					record.store();
					group.id = record.getId();
				}

				// The members: those already in the group (existing groups) and those twice in the file left out
				Map<Integer, Set<Integer>> present = new HashMap<>();
				Set<Integer> existingIds = new HashSet<>();
				members.stream().filter(m -> m.existing != null).forEach(m -> existingIds.add(m.existing.id));
				if (!existingIds.isEmpty())
				{
					tx.select(GROUPMEMBERS.GROUP_ID, GROUPMEMBERS.FOREIGN_ID)
					  .from(GROUPMEMBERS)
					  .where(GROUPMEMBERS.GROUP_ID.in(existingIds))
					  .forEach(r -> present.computeIfAbsent(r.value1(), k -> new HashSet<>()).add(r.value2()));
				}

				InsertValuesStep2<?, Integer, Integer> step = null;
				int count = 0;
				for (Member member : members)
				{
					Integer groupId = member.newGroup != null ? member.newGroup.id : member.existing.id;
					if (!present.computeIfAbsent(groupId, k -> new HashSet<>()).add(member.foreignId))
						continue;

					if (step == null)
						step = tx.insertInto(GROUPMEMBERS, GROUPMEMBERS.GROUP_ID, GROUPMEMBERS.FOREIGN_ID);
					step = step.values(groupId, member.foreignId);
					if (++count % BATCH == 0)
					{
						step.execute();
						step = null;
					}
				}
				if (step != null)
					step.execute();

				importJobStats.setGroups(newGroups.size() + existingIds.size());
				Map<Kind, Integer> added = new EnumMap<>(Kind.class);
				for (Member m : members)
				{
					Kind kind = m.newGroup != null ? m.newGroup.kind : m.existing.kind;
					added.merge(kind, 1, Integer::sum);
				}
				importJobStats.setGermplasm(added.getOrDefault(Kind.GERMPLASM, 0));
				importJobStats.setMarkers(added.getOrDefault(Kind.MARKER, 0));
				importJobStats.setLocations(added.getOrDefault(Kind.LOCATION, 0));
			});
		}
		catch (Exception e)
		{
			e.printStackTrace();
			addImportResult(ImportStatus.GENERIC_IO_ERROR, -1, e.getMessage());
		}
	}

	@Override
	protected void updateFile(ReadableWorkbook wb)
	{
		importFile(wb);
	}

	private void read(ReadableWorkbook wb)
	{
		Map<String, Sheet> sheets = new HashMap<>();
		wb.getSheets().forEach(s -> sheets.put(s.getName(), s));

		try
		{
			if (sheets.containsKey("MEMBERS") || (sheets.containsKey("GROUPS") && !sheets.containsKey("GERMPLASM")))
				readTemplate(sheets.get("GROUPS"), sheets.get("MEMBERS"));
			else
				readLegacy(sheets);
		}
		catch (Exception e)
		{
			e.printStackTrace();
			addImportResult(ImportStatus.GENERIC_IO_ERROR, -1, e.getMessage());
		}
	}

	/** The template of COUSIN: GROUPS and MEMBERS */
	private void readTemplate(Sheet groupsSheet, Sheet membersSheet)
			throws Exception
	{
		Map<String, List<NewGroup>> byName = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);

		if (groupsSheet != null)
		{
			List<Row> rows = groupsSheet.read();
			if (!rows.isEmpty() && !Objects.equals(cell(rows.get(0), 0), "Name"))
				addImportResult(ImportStatus.GENERIC_MISSING_COLUMN, 1, "GROUPS: column 'Name' not found at position 1.");
			else
			{
				for (int i = 1; i < rows.size(); i++)
				{
					Row row = rows.get(i);
					int rowNum = i + 1;
					String name = cell(row, 0);
					String type = cell(row, 1);
					String description = cell(row, 2);
					String visibility = cell(row, 3);
					if (name == null && type == null && description == null && visibility == null)
						continue;

					NewGroup group = new NewGroup();
					group.name = name;
					group.description = description;
					group.kind = Kind.of(type);

					if (StringUtils.isEmpty(name))
						addImportResult(ImportStatus.GENERIC_MISSING_REQUIRED_VALUE, rowNum, "GROUPS: required value 'Name' not found.");
					else if (name.length() > 255)
						addImportResult(ImportStatus.GENERIC_VALUE_TOO_LONG, rowNum, "GROUPS: " + name);
					if (group.kind == null)
						addImportResult(ImportStatus.GENERIC_INVALID_DATATYPE, rowNum, "GROUPS: invalid 'Type': " + type + ". Valid values are: Germplasm, Marker, Location.");
					if (StringUtils.isEmpty(visibility))
						addImportResult(ImportStatus.GENERIC_MISSING_REQUIRED_VALUE, rowNum, "GROUPS: required value 'Visibility' not found.");
					else if (visibility.equalsIgnoreCase("public"))
						group.visible = true;
					else if (!visibility.equalsIgnoreCase("private"))
						addImportResult(ImportStatus.GROUP_INVALID_GROUP_VISIBILITY, rowNum, "GROUPS: invalid 'Visibility': " + visibility + ". Valid values are: Public, Private.");

					if (!StringUtils.isEmpty(name) && group.kind != null)
					{
						List<NewGroup> same = byName.computeIfAbsent(name, n -> new ArrayList<>());
						if (same.stream().anyMatch(g -> g.kind == group.kind))
							addImportResult(ImportStatus.GENERIC_DUPLICATE_VALUE, rowNum, "GROUPS: '" + name + "' is there more than once.");
						else if (existingGroups.stream().anyMatch(g -> g.kind == group.kind && name.equalsIgnoreCase(g.name) && sees(g)))
							addImportResult(ImportStatus.GENERIC_DUPLICATE_VALUE, rowNum, "GROUPS: a " + group.kind.label.toLowerCase(Locale.ROOT) + " group named '" + name + "' exists already: use it in MEMBERS only.");
						else
							same.add(group);
					}
					newGroups.add(group);
				}
			}
		}

		if (membersSheet == null)
			return;

		List<Row> rows = membersSheet.read();
		if (!rows.isEmpty() && !Objects.equals(cell(rows.get(0), 0), "Group"))
		{
			addImportResult(ImportStatus.GENERIC_MISSING_COLUMN, 1, "MEMBERS: column 'Group' not found at position 1.");
			return;
		}

		for (int i = 1; i < rows.size(); i++)
		{
			Row row = rows.get(i);
			int rowNum = i + 1;
			String groupName = cell(row, 0);
			String item = cell(row, 1);
			if (groupName == null && item == null)
				continue;

			if (groupName == null)
			{
				addImportResult(ImportStatus.GENERIC_MISSING_REQUIRED_VALUE, rowNum, "MEMBERS: required value 'Group' not found.");
				continue;
			}
			if (item == null)
			{
				addImportResult(ImportStatus.GENERIC_MISSING_REQUIRED_VALUE, rowNum, "MEMBERS: required value 'Item' not found.");
				continue;
			}

			Member member = new Member();
			List<NewGroup> created = byName.get(groupName);
			if (created != null && created.size() == 1)
			{
				member.newGroup = created.get(0);
			}
			else if (created != null && created.size() > 1)
			{
				addImportResult(ImportStatus.GENERIC_INVALID_REFERENCE, rowNum, "MEMBERS: more than one new group is named '" + groupName + "'.");
				continue;
			}
			else
			{
				List<ExistingGroup> found = existingGroups.stream().filter(g -> groupName.equalsIgnoreCase(g.name)).toList();
				List<ExistingGroup> addable = found.stream().filter(this::canAddTo).toList();
				if (addable.size() == 1)
					member.existing = addable.get(0);
				else if (addable.size() > 1)
				{
					addImportResult(ImportStatus.GENERIC_INVALID_REFERENCE, rowNum, "MEMBERS: more than one group is named '" + groupName + "'.");
					continue;
				}
				else if (!found.isEmpty())
				{
					addImportResult(ImportStatus.GENERIC_INVALID_REFERENCE, rowNum, "MEMBERS: '" + groupName + "' is a private group: only its creator or an administrator can add members.");
					continue;
				}
				else
				{
					addImportResult(ImportStatus.GENERIC_INVALID_REFERENCE, rowNum, "MEMBERS: no group named '" + groupName + "'.");
					continue;
				}
			}

			Kind kind = member.newGroup != null ? member.newGroup.kind : member.existing.kind;
			if (kind == null)
				continue;
			member.foreignId = lookup(kind, item, rowNum, "MEMBERS: ");
			if (member.foreignId != null)
				members.add(member);
		}
	}

	/** The template of Germinate: GERMPLASM, MARKERS, LOCATIONS, a column per group */
	private void readLegacy(Map<String, Sheet> sheets)
			throws Exception
	{
		boolean any = false;
		for (Kind kind : Kind.values())
		{
			Sheet sheet = sheets.get(kind.legacySheet);
			if (sheet == null)
				continue;
			any = true;

			List<Row> rows = sheet.read();
			if (rows.size() < 3)
				continue;

			Row descriptions = rows.get(0);
			Row visibility = rows.get(1);
			Row names = rows.get(2);
			int columns = Math.max(visibility.getCellCount(), names.getCellCount());
			Map<Integer, NewGroup> byColumn = new HashMap<>();

			for (int c = 1; c < columns; c++)
			{
				String name = cell(names, c);
				String vis = cell(visibility, c);
				if (name == null && vis == null)
					continue;

				NewGroup group = new NewGroup();
				group.name = name;
				group.kind = kind;
				group.description = cell(descriptions, c);

				if (StringUtils.isEmpty(name))
					addImportResult(ImportStatus.GENERIC_MISSING_REQUIRED_VALUE, 3, kind.legacySheet + ": column " + (c + 1) + ": missing group name");
				else if (name.length() > 255)
					addImportResult(ImportStatus.GENERIC_VALUE_TOO_LONG, 3, kind.legacySheet + ": " + name);
				if (StringUtils.isEmpty(vis))
					addImportResult(ImportStatus.GENERIC_MISSING_REQUIRED_VALUE, 2, kind.legacySheet + ": column " + (c + 1) + ": missing group visibility");
				else if (vis.equalsIgnoreCase("public"))
					group.visible = true;
				else if (!vis.equalsIgnoreCase("private"))
					addImportResult(ImportStatus.GROUP_INVALID_GROUP_VISIBILITY, 2, kind.legacySheet + ": column " + (c + 1) + ": " + vis);

				newGroups.add(group);
				byColumn.put(c, group);
			}

			for (int r = 3; r < rows.size(); r++)
			{
				Row row = rows.get(r);
				int rowNum = r + 1;
				String item = cell(row, 0);
				boolean marked = false;
				List<NewGroup> groups = new ArrayList<>();
				for (int c = 1; c < row.getCellCount(); c++)
				{
					String value = cell(row, c);
					if (value == null)
						continue;
					if (!value.equalsIgnoreCase("x"))
					{
						addImportResult(ImportStatus.GROUP_INVALID_CELL_VALUE, rowNum, kind.legacySheet + ": column " + (c + 1) + ": " + value);
						continue;
					}
					marked = true;
					if (byColumn.containsKey(c))
						groups.add(byColumn.get(c));
				}
				if (item == null)
				{
					if (marked)
						addImportResult(ImportStatus.GENERIC_MISSING_REQUIRED_VALUE, rowNum, kind.legacySheet + ": missing identifier");
					continue;
				}
				if (!marked)
					continue;

				Integer id = lookup(kind, item, rowNum, kind.legacySheet + ": ");
				if (id == null)
					continue;
				for (NewGroup group : groups)
				{
					Member member = new Member();
					member.newGroup = group;
					member.foreignId = id;
					members.add(member);
				}
			}
		}

		if (!any)
			addImportResult(ImportStatus.GENERIC_MISSING_EXCEL_SHEET, -1, "Sheets 'GROUPS' and 'MEMBERS' not found.");
	}

	private Integer lookup(Kind kind, String item, int rowNum, String where)
	{
		String name = item.trim();
		Set<Integer> ids = items(kind).get(name);
		if (kind == Kind.GERMPLASM && (ids == null || ids.isEmpty()))
		{
			ids = germplasmByDisplay.get(name);
			if (ids != null && ids.size() > 1)
			{
				addImportResult(ImportStatus.GENERIC_DISPLAY_NAME_USED_BUT_NOT_UNIQUE, rowNum, where + name);
				return null;
			}
		}
		if (ids == null || ids.isEmpty())
		{
			ImportStatus status = switch (kind)
			{
				case GERMPLASM -> ImportStatus.GENERIC_INVALID_GERMPLASM;
				case MARKER -> ImportStatus.GENERIC_INVALID_MARKER;
				case LOCATION -> ImportStatus.GENERIC_INVALID_LOCATION;
			};
			addImportResult(status, rowNum, where + name);
			return null;
		}
		if (ids.size() > 1)
		{
			addImportResult(ImportStatus.GENERIC_INVALID_REFERENCE, rowNum, where + "more than one " + kind.label.toLowerCase(Locale.ROOT) + " is named '" + name + "'.");
			return null;
		}
		return ids.iterator().next();
	}

	private static String cell(Row r, int index)
	{
		try
		{
			if (index >= r.getCellCount())
				return null;
			String value = r.getCellText(index);
			if (value == null)
				return null;
			value = value.replace(" ", " ").replaceAll("\\r?\\n", " ").trim();
			return value.isEmpty() ? null : value;
		}
		catch (Exception e)
		{
			return null;
		}
	}

	@Override
	protected void postImport()
	{
		// The backup of the uploaded file (as a data resource)
		super.postImport();
	}
}
