package jhi.germinate.server.util;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import jakarta.servlet.*;
import jakarta.servlet.annotation.WebListener;
import jhi.germinate.resource.*;
import jhi.germinate.resource.enums.ServerProperty;
import jhi.germinate.server.*;
import jhi.germinate.server.resource.ResourceUtils;
import jhi.germinate.server.util.tasks.*;
import jhi.oddjob.*;

import java.io.*;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.logging.*;

/**
 * The {@link ApplicationListener} is the main {@link ServletContextListener} of the application. It's started when the application is loaded by
 * Tomcat. It contains {@link #contextInitialized(ServletContextEvent)} which is executed on start and {@link #contextDestroyed(ServletContextEvent)}
 * which is executed when the application terminates.
 *
 * @author Sebastian Raubach
 */
@WebListener
public class ApplicationListener implements ServletContextListener
{
	// TODO: Init async scheduler based on config
	public static final IScheduler SCHEDULER = new ProcessScheduler();

	private static ScheduledExecutorService backgroundScheduler;

	// COUSIN: when this instance started (a reload of the application loads this class again: a new value)
	public static final long STARTED = System.currentTimeMillis();

	@Override
	public void contextInitialized(ServletContextEvent sce)
	{
		System.setProperty("org.jooq.no-logo", "true");
		System.setProperty("org.jooq.no-tips", "true");

		logMessage();

		try
		{
			SCHEDULER.initialize();
		}
		catch (Exception e)
		{
			Logger.getLogger("").log(Level.SEVERE, e.getLocalizedMessage(), e);
		}

		File propertiesFile = PropertyWatcher.initialize();
		addSearchDashboardSection();
		DatabasePermissionCacheWatcher.initialize(propertiesFile.getParentFile());

		List<LocaleConfig> locales = ensureClientLocaleFileExists();
		ensureCarouselFileExists(locales);

		backgroundScheduler = Executors.newSingleThreadScheduledExecutor();
		// Every hour, update the dataset sizes
		backgroundScheduler.scheduleAtFixedRate(new DatasetMetaTask(), 1, 1, TimeUnit.HOURS);
		// Every minute, check the async job status
		backgroundScheduler.scheduleAtFixedRate(new DatasetExportJobCheckerTask(), 1, 15, TimeUnit.MINUTES);
		// COUSIN: imports every minute (as the comment says), so the steps after an import (counts, permissions) follow it closely
		backgroundScheduler.scheduleAtFixedRate(new DatasetImportJobCheckerTask(), 1, 1, TimeUnit.MINUTES);
		backgroundScheduler.scheduleAtFixedRate(new ImageExifReaderTask(), 5, 1440, TimeUnit.MINUTES);
		backgroundScheduler.scheduleAtFixedRate(new UserFeedbackEmailRemovalTask(), 0, 1, TimeUnit.DAYS);

		// COUSIN: the tasks that depend on the settings (PDCI, hidden pages autodiscovery, Gatekeeper users, folder cleanups,
		// database backup), checked every minute against the settings of that moment: a change is used without a restart
		// (the first check a minute after start: the start of the database is over then; at once, PDCI could deadlock with it)
		backgroundScheduler.scheduleAtFixedRate(new SettingsDrivenTasks(), 1, 1, TimeUnit.MINUTES);

		// COUSIN: a new day can start or end the embargo of datasets (CousinDatasetEmbargo): the access of the users and
		// the state of the linked data resources made again
		backgroundScheduler.scheduleAtFixedRate(new CousinEmbargoDayTask(), 1, 1, TimeUnit.MINUTES);

	}

	private void ensureCarouselFileExists(List<LocaleConfig> locales)
	{
		Gson gson = new Gson();
		try
		{
			File configFile = ResourceUtils.getFromExternal(null, "carousel.json", "template");
			Type type = new TypeToken<CarouselConfig>()
			{
			}.getType();

			if (configFile == null)
			{
				Logger.getLogger("").warning("carousel.json: the external data folder was not found");
				return;
			}

			if (!configFile.exists())
			{
				// Write a default file
				configFile.getParentFile().mkdirs();
				CarouselConfig config = new CarouselConfig();

				if (!CollectionUtils.isEmpty(locales))
					locales.forEach(l -> config.put(l.getLocale(), new ArrayList<>()));

				// Write the file back
				try (Writer writer = new OutputStreamWriter(new FileOutputStream(configFile), StandardCharsets.UTF_8))
				{
					gson.toJson(config, type, writer);
				}
			}
			else
			{
				try (Reader br = new InputStreamReader(new FileInputStream(configFile), StandardCharsets.UTF_8))
				{
					CarouselConfig config = gson.fromJson(br, type);

					if (config == null)
					{
						config = new CarouselConfig();

						if (!CollectionUtils.isEmpty(locales))
						{
							for (LocaleConfig l : locales)
							{
								config.put(l.getLocale(), new ArrayList<>());
							}
						}

						// Write the file back
						try (Writer writer = new OutputStreamWriter(new FileOutputStream(configFile), StandardCharsets.UTF_8))
						{
							gson.toJson(config, type, writer);
						}
					}
				}
			}
		}
		catch (IOException e)
		{
			Logger.getLogger("").log(Level.SEVERE, e.getLocalizedMessage(), e);
		}
	}

	/**
	 * COUSIN: "search" became a section of the home page, visible by default. A list of sections saved before it existed
	 * does not hold it: it is added once (then marked), so the search does not disappear; unticked later, it stays so.
	 */
	private static void addSearchDashboardSection()
	{
		try
		{
			if (Objects.equals(PropertyWatcher.getBoolean(ServerProperty.DASHBOARD_SECTIONS_SEARCH_ADDED), true))
				return;

			List<String> sections = PropertyWatcher.getPropertyList(ServerProperty.DASHBOARD_SECTIONS, String.class);
			if (!sections.contains("search"))
			{
				sections.add(0, "search");
				PropertyWatcher.setPropertyList(ServerProperty.DASHBOARD_SECTIONS, sections);
			}
			PropertyWatcher.setBoolean(ServerProperty.DASHBOARD_SECTIONS_SEARCH_ADDED, true);
			PropertyWatcher.storeProperties();
		}
		catch (Exception e)
		{
			Logger.getLogger("").log(Level.WARNING, e.getLocalizedMessage(), e);
		}
	}

	private List<LocaleConfig> ensureClientLocaleFileExists()
	{
		Gson gson = new Gson();
		try
		{
			File configFile = ResourceUtils.getFromExternal(null, "locales.json", "template");
			Type type = new TypeToken<ArrayList<LocaleConfig>>()
			{
			}.getType();

			if (configFile == null)
			{
				Logger.getLogger("").warning("locales.json: the external data folder was not found");
				return null;
			}

			if (!configFile.exists())
			{
				// Write a default file
				configFile.getParentFile().mkdirs();
				ArrayList<LocaleConfig> config = new ArrayList<>();
				config.add(new LocaleConfig()
						.setLocale("en_GB")
						.setName("British English")
						.setFlag("gb"));

				// Write the file back
				try (Writer writer = new OutputStreamWriter(new FileOutputStream(configFile), StandardCharsets.UTF_8))
				{
					gson.toJson(config, type, writer);
				}

				return config;
			}
			else
			{
				try (Reader br = new InputStreamReader(new FileInputStream(configFile), StandardCharsets.UTF_8))
				{
					ArrayList<LocaleConfig> config = gson.fromJson(br, type);

					if (CollectionUtils.isEmpty(config))
					{
						if (config == null)
							config = new ArrayList<>();

						config.add(new LocaleConfig()
								.setLocale("en_GB")
								.setName("British English")
								.setFlag("gb"));

						// Write the file back
						try (Writer writer = new OutputStreamWriter(new FileOutputStream(configFile), StandardCharsets.UTF_8))
						{
							gson.toJson(config, type, writer);
						}
					}

					return config;
				}
			}
		}
		catch (IOException e)
		{
			Logger.getLogger("").log(Level.SEVERE, e.getLocalizedMessage(), e);
		}

		return null;
	}

	@Override
	public void contextDestroyed(ServletContextEvent servletContextEvent)
	{
		PropertyWatcher.stopFileWatcher();
		DatabasePermissionCacheWatcher.stopFileWatcher();
		GatekeeperClient.close();

		try
		{
			SCHEDULER.destroy();
		}
		catch (Exception e)
		{
			Logger.getLogger("").log(Level.SEVERE, e.getLocalizedMessage(), e);
		}
		try
		{
			// Stop the scheduler
			if (backgroundScheduler != null)
				backgroundScheduler.shutdownNow();
		}
		catch (Exception e)
		{
			Logger.getLogger("").log(Level.SEVERE, e.getLocalizedMessage(), e);
		}

		Database.close();
	}

	/**
	 * Returns the file with the given name from the external data folder in the given sub directory structure
	 *
	 * @param filename The name of the file to return
	 * @param subdirs  Optional sub-directory structure
	 * @return The {@link File} representing the request
	 */
	public static File getFromExternal(String filename, String... subdirs)
			throws IOException
	{
		File folder = new File(PropertyWatcher.get(ServerProperty.DATA_DIRECTORY_EXTERNAL));

		if (subdirs != null)
		{
			for (String subdir : subdirs)
			{
				folder = new File(folder, subdir);
			}
		}

		File result = new File(folder, filename);

		if (!FileUtils.isSubDirectory(folder, result))
			throw new IOException("Invalid file access");

		return result;
	}

	private void logMessage()
	{
		Logger.getLogger("").log(Level.INFO, """

				@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@
				@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@
				@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@
				@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@
				@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@
				@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@
				@@@@@@@@@@@@@#################%@@@@@@@////////%@@@@@@@@@@@@
				@@@@@@@@@@@#####################@@@@@@@#///////(@@@@@@@@@@@
				@@@@@@@@@@#######################@@@@@@@@////////@@@@@@@@@@
				@@@@@@@@@((((((((@@@@@@@@@@@@@@@@@@@@@@@@@////////@@@@@@@@@
				@@@@@@@@((((((((@@@@@@@@@@@@@@@@@@@@@@@@@@@////////@@@@@@@@
				@@@@@@@((((((((@@@@@@@@@@@@@@@@@@@@@@@@@@@@@////////@@@@@@@
				@@@@@&((((((((@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@////////@@@@@@
				@@@@#(((((((/@@@@@@@@@@@@@@@@@@@@@@@((((((((((//////##%@@@@
				@@@((((((((@@@@@@@@@@@@@@@@@@@@@@@@(((((((((((((///####%@@@
				@@@(((((((@@@@@@@@@@@@@@@@@@@@@@@@(((((((((((((((/######@@@
				@@@(((((((@@@@@@@@,,,,,,,,,,,,,,,*@@@@@@@@(((((((#######@@@
				@@@((((((((@@@@@@@@,,,,,,,,,,,,,***@@@@@@@@(((((#######%@@@
				@@@@/(((((((#@@@@@@@,,,,,,,,,,,*****@@@@@@@@(((#######%@@@@
				@@@@@@((((((((@@@@@@@@@@@@@@@********@@@@@@@@########@@@@@@
				@@@@@@@((((((((@@@@@@@@@@@@@********@@@@@@@@########@@@@@@@
				@@@@@@@@((((((((@@@@@@@@@@@********@@@@@@@@########@@@@@@@@
				@@@@@@@@@((((((((@@@@@@@@@********@@@@@@@@########@@@@@@@@@
				@@@@@@@@@@((((((((///////////////@@@@@@@@########@@@@@@@@@@
				@@@@@@@@@@@((((((((////////////*@@@@@@@%#######%@@@@@@@@@@@
				@@@@@@@@@@@@@(((((((//////////@@@@@@@@########%@@@@@@@@@@@@
				@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@
				@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@
				@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@
				@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@
				@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@

				               Thanks for using Germinate!
				""");
	}
}
