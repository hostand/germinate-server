package jhi.germinate.server.resource.story;

import jakarta.annotation.security.PermitAll;
import jakarta.ws.rs.*;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.core.MediaType;
import jhi.gatekeeper.resource.PaginatedResult;
import jhi.germinate.resource.*;
import jhi.germinate.server.*;
import jhi.germinate.server.database.codegen.tables.pojos.Storysteps;
import jhi.germinate.server.resource.BaseResource;
import jhi.germinate.server.util.*;
import org.jooq.*;
import org.jooq.Record;
import org.jooq.impl.DSL;

import java.sql.*;
import java.util.*;
import java.util.stream.Collectors;

import static jhi.germinate.server.database.codegen.tables.ViewTableStories.VIEW_TABLE_STORIES;

@Path("story/table")
@Secured
@PermitAll
public class StoryTableResource extends BaseResource
{
	@POST
	@Consumes(MediaType.APPLICATION_JSON)
	@Produces(MediaType.APPLICATION_JSON)
	public PaginatedResult<List<ViewTableStoriesEnriched>> postStoryTable(PaginatedRequest request)
			throws SQLException
	{
		AuthenticationFilter.UserDetails userDetails = (AuthenticationFilter.UserDetails) securityContext.getUserPrincipal();

		// COUSIN: a story is locked only by licences to accept: the datasets the user can see (licence or not) and those
		// whose licence is accepted (or have none). A dataset the user cannot see at all (private, hidden) does not lock it:
		// its part of the step is left out when shown
		HashSet<Integer> datasetsVisible = new HashSet<>(AuthorizationFilter.getDatasetIds(req, userDetails, null, false));
		HashSet<Integer> datasetsForUser = new HashSet<>(AuthorizationFilter.getDatasetIds(req, userDetails, null, true));

		processRequest(request);
		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);
			// COUSIN: the columns known to the generated classes and the slug of the story (story_slug, unknown to them: jOOQ
			// only selects the known ones)
			Field<String> slugField = DSL.field(DSL.name(VIEW_TABLE_STORIES.getName(), "story_slug"), String.class);
			List<SelectFieldOrAsterisk> fields = new ArrayList<>(Arrays.asList(VIEW_TABLE_STORIES.fields()));
			fields.add(slugField.as("story_slug"));
			fields.add(DSL.field(DSL.name(VIEW_TABLE_STORIES.getName(), "story_tags"), String.class).as("story_tags_json"));
			// (another name: jOOQ would map the text to the list storyTags itself, and fail)
			SelectSelectStep<Record> select = context.select(fields);

			if (previousCount == -1)
				select.hint("SQL_CALC_FOUND_ROWS");

			SelectConditionStep<Record> from = select.from(VIEW_TABLE_STORIES)
													 .where(VIEW_TABLE_STORIES.STORY_VISIBILITY.eq(true)
																							   .or(VIEW_TABLE_STORIES.STORY_USER_ID.eq(userDetails.getId())));

			// Filter here!
			where(from, filters, true);

			List<ViewTableStoriesEnriched> result = new ArrayList<>();
			for (Record r : setPaginationAndOrderBy(from).fetch())
			{
				ViewTableStoriesEnriched s = r.into(ViewTableStoriesEnriched.class);
				s.setStorySlug(r.get("story_slug", String.class));
				s.setStoryTags(StoryTags.parse(r.get("story_tags_json", String.class)));
				// COUSIN: the name of its creator (the users of Gatekeeper, kept in memory by GatekeeperClient)
				ViewUserDetailsType creator = GatekeeperClient.getUser(s.getStoryUserId());
				if (creator != null)
					s.setStoryUserName(!StringUtils.isEmpty(creator.getFullName()) ? creator.getFullName() : creator.getUsername());
				result.add(s);
			}

			result.forEach(s -> {
				if (s.getStoryRequirements() != null && !CollectionUtils.isEmpty(s.getStoryRequirements().getDatasetIds()))
					s.setCanAccess(s.getStoryRequirements().getDatasetIds().stream().noneMatch(id -> datasetsVisible.contains(id) && !datasetsForUser.contains(id)));
				else
					s.setCanAccess(true);

				if (!CollectionUtils.isEmpty(s.getStorySteps()))
				{
					for (Storysteps st : s.getStorySteps())
					{
						if (!StringUtils.isEmpty(st.getDescription())) {
							String[] parts = st.getDescription().split("\n");

							st.setDescription(Arrays.stream(parts).filter(str -> !str.trim().isEmpty()).map(str -> "<p>" + str + "</p>").collect(Collectors.joining()));
						}
					}
				}
			});

			long count = previousCount == -1 ? context.fetchOne("SELECT FOUND_ROWS()").into(Long.class) : previousCount;

			return new PaginatedResult<>(result, count);
		}
	}
}
