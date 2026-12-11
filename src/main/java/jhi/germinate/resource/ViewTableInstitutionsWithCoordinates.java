package jhi.germinate.resource;

import jhi.germinate.server.database.codegen.tables.pojos.ViewTableInstitutions;
import jhi.germinate.server.util.CousinInstitutionCoordinates;

/**
 * COUSIN: a row of the institution tables (institution/table, germplasm/{id}/institution/table) with the coordinates of
 * its institution (see CousinInstitutionCoordinates), null when it has none
 */
public class ViewTableInstitutionsWithCoordinates extends ViewTableInstitutions implements CousinInstitutionCoordinates.Located
{
	private Double institutionLatitude;
	private Double institutionLongitude;

	public Double getInstitutionLatitude()
	{
		return institutionLatitude;
	}

	@Override
	public void setInstitutionLatitude(Double institutionLatitude)
	{
		this.institutionLatitude = institutionLatitude;
	}

	public Double getInstitutionLongitude()
	{
		return institutionLongitude;
	}

	@Override
	public void setInstitutionLongitude(Double institutionLongitude)
	{
		this.institutionLongitude = institutionLongitude;
	}
}
