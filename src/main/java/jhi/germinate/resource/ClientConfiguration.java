package jhi.germinate.resource;

import jhi.germinate.resource.enums.*;
import lombok.*;
import lombok.experimental.Accessors;

import java.util.List;

/**
 * @author Sebastian Raubach
 */
@NoArgsConstructor
@Getter
@Setter
@Accessors(chain = true)
public class ClientConfiguration
{
	private AuthenticationMode authMode;
	private List<String>       colorsTemplate;
	private List<String>       colorsCharts;
	private List<String>       colorsGradient;
	private String             colorPrimary;
	private Boolean            commentsEnabled;
	private List<String>       dashboardCategories;
	private List<String>       dashboardSections;
	private DataImportMode     dataImportMode;
	private String             externalLinkIdentifier;
	private String             externalLinkTemplate;
	private String             googleAnalyticsKey;
	private String             plausibleDomain;
	private Boolean            plausibleHashMode;
	private String             plausibleApiHost;
	private String             matomoUrl;
	private String             matomoSiteId;
	private String             analyticsSystem;
	// COUSIN: maintenance (everything blocked except for the administrators)
	private Boolean            maintenanceEnabled;
	// COUSIN: Gravatar (the profile pictures of the users)
	private Boolean            gravatarEnabled;
	// COUSIN: when this instance of Germinate started (a restart changes it: the page restarting it waits for that)
	private Long               serverStarted;
	private String             gatekeeperUrl;
	private List<String>       hiddenPages;
	private Boolean            registrationEnabled;
	private Boolean            showGdprNotification;
	private String             gridscoreUrl;
	private String             heliumUrl;
	private String             fieldhubUrl;
	private HiddenColumns      hiddenColumns;
	private Boolean            supportsFeedback;
	private String             genesysUrl;
	// COUSIN: whether GeoTIFFs can be uploaded (the GDAL integration on)
	private Boolean            geotiffEnabled;
	// COUSIN: the largest GeoTIFF taken, in GB (null: no limit)
	private Double             geotiffMaxFileSize;
	// COUSIN: the place of a point of a map (Nominatim) on
	private Boolean            nominatimEnabled;
	// COUSIN: the elevation of a point of a map (Open-Meteo) on
	private Boolean            openMeteoElevationEnabled;
}
