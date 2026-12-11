package jhi.germinate.server.resource.publications;

import jakarta.annotation.security.PermitAll;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.*;
import jhi.germinate.resource.enums.UserType;
import jhi.germinate.server.Database;
import jhi.germinate.server.database.codegen.tables.pojos.ViewTablePublications;
import jhi.germinate.server.resource.ContextResource;
import jhi.germinate.server.util.Secured;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;

import java.io.IOException;
import java.sql.*;

import static jhi.germinate.server.database.codegen.tables.Publicationdata.PUBLICATIONDATA;
import static jhi.germinate.server.database.codegen.tables.Publications.PUBLICATIONS;
import static jhi.germinate.server.database.codegen.tables.ViewTablePublications.VIEW_TABLE_PUBLICATIONS;

@Path("publication/{publicationId:\\d+}")
@Secured
@PermitAll
public class PublicationSpecificResource extends ContextResource
{
	@PathParam("publicationId")
	Integer publicationId;

	@GET
	@Consumes(MediaType.APPLICATION_JSON)
	@Produces(MediaType.APPLICATION_JSON)
	public Response getPublicationById()
			throws SQLException
	{
		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);

			ViewTablePublications publication = context.selectFrom(VIEW_TABLE_PUBLICATIONS)
													   .where(VIEW_TABLE_PUBLICATIONS.PUBLICATION_ID.eq(publicationId))
													   .fetchAnyInto(ViewTablePublications.class);

			if (publication == null)
				return Response.status(Response.Status.NOT_FOUND).build();
			else
				return Response.ok(publication).build();
		}
	}

	/**
	 * COUSIN: deletes the publication and every link it has (database, germplasm, datasets, groups, experiments) in one
	 * transaction. Data curators and above; 404 if there is no such publication.
	 */
	@DELETE
	@Secured(UserType.DATA_CURATOR)
	@Produces(MediaType.APPLICATION_JSON)
	public boolean deletePublication()
			throws SQLException, IOException
	{
		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);

			if (context.selectOne().from(PUBLICATIONS).where(PUBLICATIONS.ID.eq(publicationId)).fetchAny() == null)
			{
				resp.sendError(Response.Status.NOT_FOUND.getStatusCode());
				return false;
			}

			return context.transactionResult(configuration -> {
				DSLContext transaction = DSL.using(configuration);
				transaction.deleteFrom(PUBLICATIONDATA).where(PUBLICATIONDATA.PUBLICATION_ID.eq(publicationId)).execute();
				return transaction.deleteFrom(PUBLICATIONS).where(PUBLICATIONS.ID.eq(publicationId)).execute() > 0;
			});
		}
	}
}
