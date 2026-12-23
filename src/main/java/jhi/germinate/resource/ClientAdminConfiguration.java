package jhi.germinate.resource;

import lombok.*;
import lombok.experimental.Accessors;

/**
 * @author Sebastian Raubach
 */
@NoArgsConstructor
@Getter
@Setter
@Accessors(chain = true)
public class ClientAdminConfiguration extends ClientConfiguration
{
	private Integer bcryptSalt;
	private Boolean brapiEnabled;
	private String  dataDirectoryExternal;
	private String  gatekeeperUsername;
	private String  gatekeeperPassword;
	private Boolean gatekeeperRegistrationRequiresApproval;
	private Boolean pdciEnabled;
	private Integer filesDeleteAfterHoursAsync;
	private Integer filesDeleteAfterHoursTemp;
	private Boolean hiddenPagesAutodiscover;
	private Integer databaseBackupEveryDays;
	private Double databaseBackupMaxSizeGB;
	// COUSIN: the Genesys integration; the token only in the settings of the administrators (never sent to the client otherwise)
	private Boolean genesysEnabled;
	private String  genesysApiToken;
	// COUSIN: the GDAL integration, its address and token only for the administrators
	private Boolean gdalEnabled;
	private String  gdalUrl;
	private String  gdalToken;
	private Double  gdalMaxFileSize;
	// COUSIN: why a service of the map points switched itself off ("date|kind|detail"), null when none
	private String  nominatimFailure;
	private String  openMeteoElevationFailure;
}
