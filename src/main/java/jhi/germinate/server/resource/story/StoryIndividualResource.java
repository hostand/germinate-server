package jhi.germinate.server.resource.story;

import com.google.gson.Gson;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.*;
import jhi.germinate.resource.enums.*;
import jhi.germinate.server.*;
import jhi.germinate.resource.ViewTableStoriesEnriched;
import jhi.germinate.server.database.codegen.tables.records.*;
import jhi.germinate.server.database.pojo.*;
import jhi.germinate.server.resource.ContextResource;
import jhi.germinate.server.resource.images.ImageResource;
import jhi.germinate.server.util.*;
import org.glassfish.jersey.media.multipart.*;
import org.jooq.*;
import org.jooq.impl.DSL;

import java.io.File;
import java.io.*;
import java.nio.file.Files;
import java.nio.file.*;
import java.sql.*;
import java.util.Date;
import java.util.*;
import java.util.logging.Logger;

import static jhi.germinate.server.database.codegen.tables.Images.IMAGES;
import static jhi.germinate.server.database.codegen.tables.Imagetypes.IMAGETYPES;
import static jhi.germinate.server.database.codegen.tables.Publications.PUBLICATIONS;
import static jhi.germinate.server.database.codegen.tables.Stories.STORIES;
import static jhi.germinate.server.database.codegen.tables.Storysteps.STORYSTEPS;

@Path("story")
@Secured(UserType.DATA_CURATOR)
public class StoryIndividualResource extends ContextResource
{
	@DELETE
	@Path("/{storyId:\\d+}/step/{storyStepId:\\d+}")
	@Consumes(MediaType.APPLICATION_JSON)
	@Produces(MediaType.APPLICATION_JSON)
	public Response deleteStoryStep(@PathParam("storyId") Integer storyId, @PathParam("storyStepId") Integer storyStepId)
			throws SQLException
	{
		if (storyId == null || storyStepId == null)
			return Response.status(Response.Status.NOT_FOUND).build();

		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);

			StoriesRecord story = context.selectFrom(STORIES).where(STORIES.ID.eq(storyId)).fetchAny();

			if (story == null)
				return Response.status(Response.Status.NOT_FOUND).build();

			Result<StorystepsRecord> steps = context.selectFrom(STORYSTEPS).where(STORYSTEPS.STORY_ID.eq(storyId)).orderBy(STORYSTEPS.STORY_INDEX).fetch();

			Optional<StorystepsRecord> stepToDelete = steps.stream().filter(s -> Objects.equals(s.getId(), storyStepId)).findFirst();

			if (stepToDelete.isEmpty())
				return Response.status(Response.Status.NOT_FOUND).build();

			int index = stepToDelete.get().getStoryIndex();

			for (StorystepsRecord record : steps)
			{
				if (Objects.equals(record.getId(), storyStepId))
				{
					record.delete();
				}
				else if (record.getStoryIndex() > index)
				{
					record.setStoryIndex(record.getStoryIndex() - 1);
					record.store(STORYSTEPS.STORY_INDEX);
				}
			}

			// COUSIN: the datasets/groups the story needs: those of the steps left
			updateRequirements(context, story);

			return Response.ok().build();
		}
	}

	@POST
	@Path("/{storyId:\\d+}/step")
	@Consumes(MediaType.MULTIPART_FORM_DATA)
	@Produces(MediaType.APPLICATION_JSON)
	public Response postStoryStep(@PathParam("storyId") Integer storyId,
								  @FormDataParam("stepName") String stepName,
								  @FormDataParam("stepDescription") String stepDescription,
								  @FormDataParam("image") InputStream image,
								  @FormDataParam("image") FormDataContentDisposition fileDetails,
								  @FormDataParam("pageConfig") String pageConfig,
								  @FormDataParam("storyIndex") Integer storyIndex)
			throws SQLException, IOException
	{
		if (StringUtils.isEmpty(pageConfig))
		{
			Logger.getLogger("").warning("Empty pageConfig parameter");
			return Response.status(Response.Status.BAD_REQUEST).build();
		}

		StoryStepConfig config;
		try
		{
			config = new Gson().fromJson(pageConfig, StoryStepConfig.class);
		}
		catch (Exception e)
		{
			Logger.getLogger("").warning("Invalid StoryStepConfig: " + pageConfig);
			return Response.status(Response.Status.BAD_REQUEST).build();
		}

		if (storyId == null || config == null || config.getRouter() == null || StringUtils.isEmpty(config.getRouter().getName()) || StringUtils.isEmpty(stepName) || StringUtils.isEmpty(stepDescription))
		{
			Logger.getLogger("").warning("Invalid required parameter.");
			return Response.status(Response.Status.BAD_REQUEST).build();
		}

		if (storyIndex == null)
			storyIndex = 0;

		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);

			StoriesRecord story = context.selectFrom(STORIES).where(STORIES.ID.eq(storyId)).fetchAny();

			if (story == null)
				return Response.status(Response.Status.NOT_FOUND).build();

			Result<StorystepsRecord> steps = context.selectFrom(STORYSTEPS).where(STORYSTEPS.STORY_ID.eq(storyId)).orderBy(STORYSTEPS.STORY_INDEX).fetch();

			for (StorystepsRecord step : steps)
			{
				if (step.getStoryIndex() >= storyIndex)
				{
					step.setStoryIndex(step.getStoryIndex() + 1);
					step.store(STORYSTEPS.STORY_INDEX);
				}
			}

			StorystepsRecord newStep = context.newRecord(STORYSTEPS);
			newStep.setName(stepName);
			newStep.setDescription(stepDescription);
			newStep.setStoryId(storyId);
			newStep.setStoryIndex(storyIndex);
			newStep.setPageConfig(config);
			boolean successful = newStep.store() > 0;

			// COUSIN: the datasets/groups the story needs, from all its steps (their route and the datasets of their page
			// state, pageDetails.datasetIds). Upstream reset them whenever there were some (each step dropped those of the
			// steps before it) and left them null on a new story (the first step on a dataset page: NullPointerException)
			updateRequirements(context, story);

			if (image != null)
			{
				ImagetypesRecord imageType = context.selectFrom(IMAGETYPES)
													.where(IMAGETYPES.REFERENCE_TABLE.eq("storysteps"))
													.fetchAny();

				File folder = new File(new File(new File(PropertyWatcher.get(ServerProperty.DATA_DIRECTORY_EXTERNAL), "images"), ImageResource.ImageType.storysteps.name()), "upload");
				folder.mkdirs();

				String itemName = fileDetails.getFileName();
				String uuid = UUID.randomUUID().toString();
				String extension = itemName.substring(itemName.lastIndexOf(".") + 1);
				File targetFile = new File(folder, uuid + "." + extension);

				if (!FileUtils.isSubDirectory(folder, targetFile))
					return Response.status(Response.Status.BAD_REQUEST).build();

				Files.copy(image, targetFile.toPath(), StandardCopyOption.REPLACE_EXISTING);

				ImagesRecord imagesRecord = context.newRecord(IMAGES);
				imagesRecord.setForeignId(story.getId());
				imagesRecord.setImagetypeId(imageType.getId());
				// COUSIN: the description of the step (was the name of the file); its name is the name of the step (the view
				// of the images); the tags of the story
				imagesRecord.setDescription(stepDescription);
				imagesRecord.setPath("upload/" + targetFile.getName());
				imagesRecord.store();

				newStep.setImageId(imagesRecord.getId());
				newStep.store(STORYSTEPS.IMAGE_ID);

				StoryImageTags.add(context, Collections.singletonList(imagesRecord.getId()), StoryTags.parse(context.select(StoryTags.FIELD).from(STORIES).where(STORIES.ID.eq(storyId)).fetchOne(StoryTags.FIELD)));
			}

			if (successful)
				return Response.status(Response.Status.OK).build();
			else
				return Response.status(Response.Status.INTERNAL_SERVER_ERROR).build();
		}
	}

	@POST
	@Consumes(MediaType.MULTIPART_FORM_DATA)
	@Produces(MediaType.APPLICATION_JSON)
	public Response postStory(@FormDataParam("storyName") String storyName,
							  @FormDataParam("storyDescription") String storyDescription,
							  @FormDataParam("image") InputStream image,
							  @FormDataParam("image") FormDataContentDisposition fileDetails,
							  @FormDataParam("storyCreatedOn") String storyCreatedOn,
							  @FormDataParam("publicationId") Integer publicationId,
							  @FormDataParam("storyVisibility") Boolean storyVisibility,
							  @FormDataParam("storyFeatured") Boolean storyFeatured,
							  @FormDataParam("storySlug") String storySlug,
							  @FormDataParam("storyTags") String storyTags)
			throws SQLException, IOException
	{
		if (StringUtils.isEmpty(storyName) || StringUtils.isEmpty(storyDescription))
			return Response.status(Response.Status.BAD_REQUEST).build();

		Date d;

		try
		{
			d = GsonUtil.parseDate(storyCreatedOn);
		}
		catch (Exception e)
		{
			d = new Date();
		}

		// COUSIN: the slug of the link of the story (#/story/<slug>), optional
		storySlug = normalizeSlug(storySlug);
		if (storySlug != null && !isValidSlug(storySlug))
			return Response.status(Response.Status.BAD_REQUEST).build();

		if (storyVisibility == null)
			storyVisibility = false;
		if (storyFeatured == null)
			storyFeatured = false;

		AuthenticationFilter.UserDetails userDetails = (AuthenticationFilter.UserDetails) securityContext.getUserPrincipal();

		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);

			if (publicationId != null)
			{
				boolean publicationExists = context.fetchExists(PUBLICATIONS, PUBLICATIONS.ID.eq(publicationId));

				if (!publicationExists)
					return Response.status(Response.Status.NOT_FOUND).build();
			}

			if (storySlug != null && isSlugTaken(context, storySlug, null))
				return Response.status(Response.Status.CONFLICT).build();

			StoriesRecord story = context.newRecord(STORIES);
			story.setName(storyName);
			story.setDescription(storyDescription);
			story.setCreatedOn(new Timestamp(d.getTime()));
			story.setVisibility(storyVisibility);
			story.setFeatured(storyFeatured);
			story.setPublicationId(publicationId);
			story.setUserId(userDetails.getId());
			boolean successful = story.store() > 0;

			if (successful)
				context.update(STORIES)
					   .set(SLUG, storySlug)
					   .set(StoryTags.FIELD, StoryTags.toJson(StoryTags.parse(storyTags)))
					   .where(STORIES.ID.eq(story.getId())).execute();

			if (image != null)
			{
				ImagetypesRecord imageType = context.selectFrom(IMAGETYPES)
													.where(IMAGETYPES.REFERENCE_TABLE.eq("storysteps"))
													.fetchAny();

				File folder = new File(new File(new File(PropertyWatcher.get(ServerProperty.DATA_DIRECTORY_EXTERNAL), "images"), ImageResource.ImageType.storysteps.name()), "upload");
				folder.mkdirs();

				String itemName = fileDetails.getFileName();
				String uuid = UUID.randomUUID().toString();
				String extension = itemName.substring(itemName.lastIndexOf(".") + 1);
				File targetFile = new File(folder, uuid + "." + extension);

				if (!FileUtils.isSubDirectory(folder, targetFile))
					return Response.status(Response.Status.BAD_REQUEST).build();

				Files.copy(image, targetFile.toPath(), StandardCopyOption.REPLACE_EXISTING);

				ImagesRecord imagesRecord = context.newRecord(IMAGES);
				imagesRecord.setForeignId(story.getId());
				imagesRecord.setImagetypeId(imageType.getId());
				// COUSIN: the description of the story (was the name of the file); its name is the name of the story (the view
				// of the images); the tags of the story
				imagesRecord.setDescription(storyDescription);
				imagesRecord.setPath("upload/" + targetFile.getName());
				imagesRecord.store();

				story.setImageId(imagesRecord.getId());
				story.store(STORIES.IMAGE_ID);

				StoryImageTags.add(context, Collections.singletonList(imagesRecord.getId()), StoryTags.parse(storyTags));
			}

			if (successful)
				return Response.status(Response.Status.OK).build();
			else
				return Response.status(Response.Status.INTERNAL_SERVER_ERROR).build();
		}
	}

	@PATCH
	@Path("/{storyId:\\d+}")
	@Consumes(MediaType.APPLICATION_JSON)
	@Produces(MediaType.APPLICATION_JSON)
	public Response patchStory(@PathParam("storyId") Integer storyId, ViewTableStoriesEnriched update)
			throws SQLException, IOException
	{
		if (storyId == null || update == null || StringUtils.isEmpty(update.getStoryName()) || StringUtils.isEmpty(update.getStoryDescription()))
			return Response.status(Response.Status.BAD_REQUEST).build();

		// COUSIN: the slug of the link of the story (#/story/<slug>), optional
		String slug = normalizeSlug(update.getStorySlug());
		if (slug != null && !isValidSlug(slug))
			return Response.status(Response.Status.BAD_REQUEST).build();

		AuthenticationFilter.UserDetails userDetails = (AuthenticationFilter.UserDetails) securityContext.getUserPrincipal();

		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);

			if (slug != null && isSlugTaken(context, slug, storyId))
				return Response.status(Response.Status.CONFLICT).build();

			if (update.getPublicationId() != null)
			{
				boolean publicationExists = context.fetchExists(PUBLICATIONS, PUBLICATIONS.ID.eq(update.getPublicationId()));

				if (!publicationExists)
					return Response.status(Response.Status.NOT_FOUND).build();
			}

			StoriesRecord story = context.selectFrom(STORIES)
										 .where(STORIES.ID.eq(storyId))
										 .and(STORIES.VISIBILITY.eq(true)
																.or(STORIES.USER_ID.eq(userDetails.getId())))
										 .fetchAny();

			if (story == null)
				return Response.status(Response.Status.NOT_FOUND).build();

			story.setName(update.getStoryName());
			story.setDescription(update.getStoryDescription());
			story.setVisibility(update.getStoryVisibility());
			story.setFeatured(update.getStoryFeatured());
			story.setPublicationId(update.getPublicationId());
			story.setCreatedOn(update.getStoryCreatedOn());

			boolean stored = story.store() > 0;
			List<String> tags = StoryTags.normalize(update.getStoryTags());
			context.update(STORIES)
				   .set(SLUG, slug)
				   .set(StoryTags.FIELD, StoryTags.toJson(tags))
				   .where(STORIES.ID.eq(storyId)).execute();

			// COUSIN: the tags of the story on its images too (its cover and those of its steps); added only, the tags
			// given to an image by hand stay
			List<Integer> imageIds = new ArrayList<>();
			if (story.getImageId() != null)
				imageIds.add(story.getImageId());
			imageIds.addAll(context.select(STORYSTEPS.IMAGE_ID).from(STORYSTEPS).where(STORYSTEPS.STORY_ID.eq(storyId)).and(STORYSTEPS.IMAGE_ID.isNotNull()).fetchInto(Integer.class));
			StoryImageTags.add(context, imageIds, tags);

			return Response.ok(stored).build();
		}
	}

	@DELETE
	@Path("/{storyId:\\d+}")
	@Consumes(MediaType.APPLICATION_JSON)
	@Produces(MediaType.APPLICATION_JSON)
	public Response deleteStoryById(@PathParam("storyId") Integer storyId)
			throws SQLException
	{
		if (storyId == null)
			return Response.status(Response.Status.BAD_REQUEST).build();

		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);

			StoriesRecord match = context.selectFrom(STORIES).where(STORIES.ID.eq(storyId)).fetchAny();

			if (match == null)
				return Response.status(Response.Status.NOT_FOUND).build();

			match.delete();

			ImagetypesRecord imageType = context.selectFrom(IMAGETYPES)
												.where(IMAGETYPES.REFERENCE_TABLE.eq("storysteps"))
												.fetchAny();

			// Select any image of the `storysteps` type that does NOT have a story referencing it and NOT have a story step referencing it
			Result<ImagesRecord> looseImages = context.selectFrom(IMAGES).where(IMAGES.IMAGETYPE_ID.eq(imageType.getId()))
													  .andNotExists(DSL.selectOne().from(STORIES).where(STORIES.IMAGE_ID.eq(IMAGES.ID)))
													  .andNotExists(DSL.selectOne().from(STORYSTEPS).where(STORYSTEPS.IMAGE_ID.eq(IMAGES.ID)))
													  .fetch();

			if (looseImages.size() > 0)
			{
				File folder = new File(new File(PropertyWatcher.get(ServerProperty.DATA_DIRECTORY_EXTERNAL), "images"), ImageResource.ImageType.storysteps.name());

				for (ImagesRecord image : looseImages)
				{
					File imageFile = new File(folder, image.getPath());

					if (!FileUtils.isSubDirectory(folder, imageFile))
						continue;

					// Delete the image file as well as the image record in the database
					imageFile.delete();
					image.delete();
				}
			}

			return Response.ok().build();
		}
	}

	// COUSIN: the slug column of the stories (unknown to the generated classes)
	private static final Field<String> SLUG    = DSL.field(DSL.name("stories", "slug"), String.class);
	private static final String        SLUG_RE = "^[a-z0-9]+(-[a-z0-9]+)*$";

	private static String normalizeSlug(String slug)
	{
		if (slug == null)
			return null;
		slug = slug.trim().toLowerCase(Locale.ROOT);
		return slug.isEmpty() ? null : slug;
	}

	private static boolean isValidSlug(String slug)
	{
		return slug.length() <= 100 && slug.matches(SLUG_RE);
	}

	private static boolean isSlugTaken(DSLContext context, String slug, Integer exceptStoryId)
	{
		Condition c = SLUG.eq(slug);
		if (exceptStoryId != null)
			c = c.and(STORIES.ID.ne(exceptStoryId));
		return context.fetchExists(STORIES, c);
	}

	/**
	 * COUSIN: the datasets and groups a story needs, from all its steps: the route parameters (datasetId, datasetIds,
	 * groupId) and the datasets of the page state saved with the step (pageDetails.datasetIds, comma separated).
	 */
	private static void updateRequirements(DSLContext context, StoriesRecord story)
	{
		Set<Integer> datasetIds = new HashSet<>();
		Set<Integer> groupIds = new HashSet<>();

		for (StorystepsRecord step : context.selectFrom(STORYSTEPS).where(STORYSTEPS.STORY_ID.eq(story.getId())).fetch())
		{
			StoryStepConfig config = step.getPageConfig();
			if (config == null)
				continue;

			RouterConfig r = config.getRouter();
			if (r != null && r.getParams() != null)
			{
				addIds(datasetIds, r.getParams().get("datasetId"));
				addIds(datasetIds, r.getParams().get("datasetIds"));
				addIds(groupIds, r.getParams().get("groupId"));
			}
			if (config.getPageDetails() != null)
				addIds(datasetIds, config.getPageDetails().get("datasetIds"));
		}

		story.setRequirements(new StoryRequirements().setDatasetIds(datasetIds).setGroupIds(groupIds));
		story.store(STORIES.REQUIREMENTS);
	}

	private static void addIds(Set<Integer> target, String value)
	{
		if (StringUtils.isEmpty(value))
			return;
		for (String p : value.split(","))
		{
			try
			{
				target.add(Integer.parseInt(p.trim()));
			}
			catch (NumberFormatException e)
			{
				// Not an id: left out
			}
		}
	}
}
