package jhi.germinate.server.util;

import jhi.germinate.server.database.codegen.enums.AttributesDatatype;
import jhi.germinate.server.database.codegen.tables.records.AttributesRecord;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;

import java.sql.Timestamp;

import static jhi.germinate.server.database.codegen.tables.Attributedata.ATTRIBUTEDATA;
import static jhi.germinate.server.database.codegen.tables.Attributes.ATTRIBUTES;

/**
 * COUSIN: the additional attribute LASTUPDATE ("Last update of this germplasm") of a germplasm, set to the date and
 * time of the database (YYYY-MM-DD HH:MM:SS) whenever the germplasm is edited: its MCPD, additional attributes,
 * institutions or location (the MCPD import in update mode does the same, see germinate-importer CousinColumns). The
 * attribute is made on first use. It is set by the server only: an edit of LASTUPDATE itself is refused.
 */
public class CousinLastUpdate
{
	public static final String NAME        = "LASTUPDATE";
	public static final String DESCRIPTION = "Last update of this germplasm";

	public static void touch(DSLContext context, Integer germplasmId)
	{
		if (germplasmId == null)
			return;

		// Its passport changed: the PDCI calculated again soon
		CousinPdci.request();

		AttributesRecord attribute = context.selectFrom(ATTRIBUTES)
											.where(ATTRIBUTES.NAME.eq(NAME))
											.and(ATTRIBUTES.TARGET_TABLE.eq("germinatebase"))
											.orderBy(ATTRIBUTES.ID.desc())
											.limit(1)
											.fetchAny();
		if (attribute == null)
		{
			attribute = context.newRecord(ATTRIBUTES);
			attribute.setName(NAME);
			attribute.setDescription(DESCRIPTION);
			attribute.setDatatype(AttributesDatatype.text);
			attribute.setTargetTable("germinatebase");
			attribute.setCreatedOn(new Timestamp(System.currentTimeMillis()));
			attribute.store();
		}

		String now = context.select(DSL.field("DATE_FORMAT(NOW(), '%Y-%m-%d %H:%i:%s')", String.class)).fetchOne(0, String.class);

		context.deleteFrom(ATTRIBUTEDATA)
			   .where(ATTRIBUTEDATA.ATTRIBUTE_ID.eq(attribute.getId()))
			   .and(ATTRIBUTEDATA.FOREIGN_ID.eq(germplasmId))
			   .execute();
		context.insertInto(ATTRIBUTEDATA, ATTRIBUTEDATA.ATTRIBUTE_ID, ATTRIBUTEDATA.FOREIGN_ID, ATTRIBUTEDATA.VALUE, ATTRIBUTEDATA.CREATED_ON)
			   .values(attribute.getId(), germplasmId, now, new Timestamp(System.currentTimeMillis()))
			   .execute();
	}
}
