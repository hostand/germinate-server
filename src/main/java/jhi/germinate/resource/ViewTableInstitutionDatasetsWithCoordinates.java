package jhi.germinate.resource;

import jhi.germinate.server.database.codegen.tables.pojos.ViewTableInstitutionDatasets;
import jhi.germinate.server.util.CousinInstitutionCoordinates;

/**
 * COUSIN: a row of the institution datasets table (institution/dataset/table) with the coordinates of its institution
 * (see CousinInstitutionCoordinates), null when it has none
 */
public class ViewTableInstitutionDatasetsWithCoordinates extends ViewTableInstitutionDatasets implements CousinInstitutionCoordinates.Located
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
