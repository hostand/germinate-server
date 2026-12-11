package jhi.germinate.server.resource.images;

import jakarta.ws.rs.Path;
import jhi.gatekeeper.resource.PaginatedResult;
import jhi.germinate.resource.PaginatedRequest;
import jhi.germinate.server.Database;
import jhi.germinate.server.database.codegen.tables.pojos.ViewTableImages;
import jhi.germinate.server.resource.BaseResource;
import jhi.germinate.server.util.Secured;
import org.jooq.*;

import jakarta.annotation.security.PermitAll;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import org.jooq.Record;

import java.sql.*;
import java.util.*;

import static jhi.germinate.server.database.codegen.tables.ViewTableImages.*;

@Path("image/table")
@Secured
@PermitAll
public class ImageTableResource extends BaseResource
{
	@POST
	@Consumes(MediaType.APPLICATION_JSON)
	@Produces(MediaType.APPLICATION_JSON)
	public PaginatedResult<List<CousinImage>> getJson(PaginatedRequest request)
		throws SQLException
	{
		processRequest(request);
		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);
			SelectSelectStep<Record> select = context.select();

			if (previousCount == -1)
				select.hint("SQL_CALC_FOUND_ROWS");

			SelectJoinStep<Record> from = select.from(VIEW_TABLE_IMAGES);

			// Filter here!
			where(from, filters);

			List<CousinImage> result = setPaginationAndOrderBy(from)
				.fetch()
				.into(CousinImage.class);

			// Read right after the paged query: FOUND_ROWS() belongs to the last query of the connection
			long count = previousCount == -1 ? context.fetchOne("SELECT FOUND_ROWS()").into(Long.class) : previousCount;

			// COUSIN: the images from an external source (Genesys): the source and the address of the original
			Map<Integer, CousinImage> byId = new HashMap<>();
			result.forEach(i -> byId.put(i.getImageId(), i));
			if (!byId.isEmpty())
			{
				String marks = String.join(",", Collections.nCopies(byId.size(), "?"));
				context.fetch("SELECT image_id, source, url FROM cousin_image_sources WHERE image_id IN (" + marks + ")", byId.keySet().toArray())
					   .forEach(r -> {
						   CousinImage image = byId.get(r.get(0, Integer.class));
						   if (image != null)
						   {
							   image.cousinSource = r.get(1, String.class);
							   image.cousinSourceUrl = r.get(2, String.class);
						   }
					   });
			}

			return new PaginatedResult<>(result, count);
		}
	}

	/** COUSIN: an image with where it came from (cousin_image_sources), when it came from an external source */
	public static class CousinImage extends ViewTableImages
	{
		public String cousinSource;
		public String cousinSourceUrl;

		public String getCousinSource()
		{
			return cousinSource;
		}

		public String getCousinSourceUrl()
		{
			return cousinSourceUrl;
		}
	}
}
