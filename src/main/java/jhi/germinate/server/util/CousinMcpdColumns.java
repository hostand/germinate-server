package jhi.germinate.server.util;

import org.jooq.*;
import org.jooq.impl.*;

import java.util.*;

import static jhi.germinate.server.database.codegen.tables.Germinatebase.GERMINATEBASE;
import static jhi.germinate.server.database.codegen.tables.Mcpd.MCPD;

/**
 * COUSIN: the columns and tables of the migration V4.26.12.08.200 (ex-situ / in-situ germplasm), which the prebuilt
 * jOOQ classes (germinate-codegen jar) don't know: plain jOOQ fields and tables.
 */
public class CousinMcpdColumns
{
	/** germinatebase.conservation: E ex-situ, I in-situ */
	public static final Field<String> CONSERVATION = DSL.field(DSL.name("germinatebase", "conservation"), SQLDataType.CHAR(1));

	public static final Field<String>  NICODE      = DSL.field(DSL.name("mcpd", "nicode"), SQLDataType.VARCHAR(255));
	public static final Field<String>  INSTNAME    = DSL.field(DSL.name("mcpd", "instname"), SQLDataType.CLOB);
	public static final Field<String>  LIAISONCODE = DSL.field(DSL.name("mcpd", "liaisoncode"), SQLDataType.VARCHAR(255));
	public static final Field<String>  LIAISONNAME = DSL.field(DSL.name("mcpd", "liaisonname"), SQLDataType.CLOB);
	public static final Field<String>  ACCEURL     = DSL.field(DSL.name("mcpd", "acceurl"), SQLDataType.CLOB);
	public static final Field<Integer> AEGISSTAT   = DSL.field(DSL.name("mcpd", "aegisstat"), SQLDataType.INTEGER);
	public static final Field<Integer> HISTORIC    = DSL.field(DSL.name("mcpd", "historic"), SQLDataType.INTEGER);

	/** The mcpd columns, by MCPD field code */
	public static final Map<String, Field<?>> COLUMNS = new LinkedHashMap<>();

	/** The descriptors with several codes: field code -> { link table, code table } */
	public static final Map<String, String[]> CODE_LINKS = new LinkedHashMap<>();

	static
	{
		COLUMNS.put("NICODE", NICODE);
		COLUMNS.put("INSTNAME", INSTNAME);
		COLUMNS.put("LIAISONCODE", LIAISONCODE);
		COLUMNS.put("LIAISONNAME", LIAISONNAME);
		COLUMNS.put("ACCEURL", ACCEURL);
		COLUMNS.put("AEGISSTAT", AEGISSTAT);
		COLUMNS.put("HISTORIC", HISTORIC);

		CODE_LINKS.put("POPSRC", new String[]{"mcpd_popsrc", "populationsource"});
		CODE_LINKS.put("SITEPROT", new String[]{"mcpd_siteprot", "siteprotection"});
		CODE_LINKS.put("CONSACTION", new String[]{"mcpd_consaction", "consaction"});
	}

	public static Table<?> linkTable(String field)
	{
		return DSL.table(DSL.name(CODE_LINKS.get(field)[0]));
	}

	public static Field<Integer> linkGermplasm(String field)
	{
		return DSL.field(DSL.name(CODE_LINKS.get(field)[0], "germinatebase_id"), SQLDataType.INTEGER);
	}

	public static Field<Integer> linkCode(String field)
	{
		return DSL.field(DSL.name(CODE_LINKS.get(field)[0], "code"), SQLDataType.INTEGER);
	}

	/** The codes of one of CODE_LINKS for the germplasm of the query (MCPD.GERMINATEBASE_ID), as "0;2;3", or null */
	public static Field<String> codes(String field, Field<Integer> germplasmId)
	{
		return DSL.select(DSL.groupConcat(linkCode(field)).orderBy(linkCode(field)).separator(";"))
				  .from(linkTable(field))
				  .where(linkGermplasm(field).eq(germplasmId))
				  .asField();
	}

	public static Field<String> codes(String field)
	{
		return codes(field, MCPD.GERMINATEBASE_ID);
	}

	/** The conservation of the germplasm of the query (germinatebase joined) */
	public static Field<String> conservation()
	{
		return DSL.field(DSL.name(GERMINATEBASE.getName(), "conservation"), SQLDataType.CHAR(1));
	}
}
