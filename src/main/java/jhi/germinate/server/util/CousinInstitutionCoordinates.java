package jhi.germinate.server.util;

import org.jooq.*;
import org.jooq.impl.*;

import java.math.BigDecimal;
import java.util.*;

import static jhi.germinate.server.database.codegen.tables.Institutions.*;

/**
 * COUSIN: the coordinates of the institutions (institutions.latitude/longitude, migration
 * V4.26.12.07.200__cousin_institution_coordinates), which the generated classes (germinate-codegen) do not know: the
 * columns as plain jOOQ fields, and the coordinates of the rows of an institution table set after they are read.
 */
public class CousinInstitutionCoordinates
{
	public static final Field<BigDecimal> LATITUDE  = DSL.field(DSL.name("institutions", "latitude"), SQLDataType.DECIMAL(64, 10));
	public static final Field<BigDecimal> LONGITUDE = DSL.field(DSL.name("institutions", "longitude"), SQLDataType.DECIMAL(64, 10));

	/** A row of an institution table that takes the coordinates of its institution */
	public interface Located
	{
		Integer getInstitutionId();

		void setInstitutionLatitude(Double latitude);

		void setInstitutionLongitude(Double longitude);
	}

	/** The coordinates of the institutions of these rows set on them (rows without both coordinates keep none) */
	public static <T extends Located> List<T> fill(DSLContext context, List<T> rows)
	{
		Set<Integer> ids = new HashSet<>();
		for (T row : rows)
		{
			if (row.getInstitutionId() != null)
				ids.add(row.getInstitutionId());
		}
		if (ids.isEmpty())
			return rows;

		Map<Integer, double[]> coordinates = new HashMap<>();
		context.select(INSTITUTIONS.ID, LATITUDE, LONGITUDE)
			   .from(INSTITUTIONS)
			   .where(INSTITUTIONS.ID.in(ids))
			   .and(LATITUDE.isNotNull())
			   .and(LONGITUDE.isNotNull())
			   .forEach(r -> coordinates.put(r.get(INSTITUTIONS.ID), new double[]{r.get(LATITUDE).doubleValue(), r.get(LONGITUDE).doubleValue()}));

		for (T row : rows)
		{
			double[] point = coordinates.get(row.getInstitutionId());
			if (point != null)
			{
				row.setInstitutionLatitude(point[0]);
				row.setInstitutionLongitude(point[1]);
			}
		}

		return rows;
	}
}
