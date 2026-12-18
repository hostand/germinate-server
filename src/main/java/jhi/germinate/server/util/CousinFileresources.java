package jhi.germinate.server.util;

import jhi.germinate.resource.enums.UserType;
import jhi.germinate.server.AuthenticationFilter;
import jhi.germinate.server.database.codegen.tables.pojos.ViewTableFileresources;
import jhi.germinate.server.resource.datasets.DatasetTableResource;
import org.jooq.*;
import org.jooq.impl.*;

import java.util.*;

import static jhi.germinate.server.database.codegen.tables.Usergroupmembers.USERGROUPMEMBERS;
import static jhi.germinate.server.database.codegen.tables.ViewTableDatasets.VIEW_TABLE_DATASETS;

/**
 * COUSIN: the states (public, private, hidden; the datasetstates of the datasets) and the permissions of the data
 * resources (migration V4.26.12.09.100). As the datasets (DatasetTableResource.getVisibilityCondition):
 * <ul>
 * <li>public: everybody;</li>
 * <li>private: administrators, and the users and members of the user groups given a permission on the resource;</li>
 * <li>hidden: only its creator (fileresources.created_by) and administrators; permissions do not apply.</li>
 * </ul>
 * A resource linked to datasets follows them: its state is that of its datasets (the most restricted one: hidden, then
 * private, then public; kept in the database by syncWithDatasets) and the users who see all of them see it (dataset
 * permissions, the creator of a hidden dataset); its own permissions do not apply. A resource without dataset: its own
 * state and permissions. Editing and deleting: its creator and the administrators only (canEdit). The jOOQ classes of
 * the codegen jar don't know the new columns and table, hence plain names.
 */
public class CousinFileresources
{
	public static final String PUBLIC  = "public";
	public static final String PRIVATE = "private";
	public static final String HIDDEN  = "hidden";

	public static final Table<?>       PERMISSIONS                = DSL.table(DSL.name("fileresourcepermissions"));
	public static final Field<Integer> PERMISSIONS_FILERESOURCE_ID = DSL.field(DSL.name("fileresourcepermissions", "fileresource_id"), SQLDataType.INTEGER);
	public static final Field<Integer> PERMISSIONS_USER_ID        = DSL.field(DSL.name("fileresourcepermissions", "user_id"), SQLDataType.INTEGER);
	public static final Field<Integer> PERMISSIONS_GROUP_ID       = DSL.field(DSL.name("fileresourcepermissions", "group_id"), SQLDataType.INTEGER);

	/** Columns of fileresources */
	public static final Field<Integer> STATE_ID   = DSL.field(DSL.name("fileresources", "fileresourcestate_id"), SQLDataType.INTEGER);
	public static final Field<Integer> CREATED_BY = DSL.field(DSL.name("fileresources", "created_by"), SQLDataType.INTEGER);

	/** Columns of view_table_fileresources */
	public static final Field<String>  VIEW_STATE      = DSL.field(DSL.name("view_table_fileresources", "fileresource_state"), SQLDataType.VARCHAR).as("fileresource_state");
	public static final Field<Integer> VIEW_CREATED_BY = DSL.field(DSL.name("view_table_fileresources", "fileresource_created_by"), SQLDataType.INTEGER).as("fileresource_created_by");

	/**
	 * The condition of the resources this user can see (the resource id given by the field, e.g. FILERESOURCES.ID):
	 * always true for administrators.
	 */
	public static Condition visible(Field<Integer> fileresourceId, AuthenticationFilter.UserDetails user)
	{
		if (user != null && user.isAtLeast(UserType.ADMIN))
			return DSL.trueCondition();

		Table<?> resource = DSL.table(DSL.name("fileresources")).as("cousin_fr");
		Field<Integer> id = DSL.field(DSL.name("cousin_fr", "id"), SQLDataType.INTEGER);
		Field<Integer> stateId = DSL.field(DSL.name("cousin_fr", "fileresourcestate_id"), SQLDataType.INTEGER);
		Field<Integer> createdBy = DSL.field(DSL.name("cousin_fr", "created_by"), SQLDataType.INTEGER);
		Table<?> states = DSL.table(DSL.name("datasetstates")).as("cousin_frs");
		Field<Integer> statesId = DSL.field(DSL.name("cousin_frs", "id"), SQLDataType.INTEGER);
		Field<String> state = DSL.field(DSL.name("cousin_frs", "name"), SQLDataType.VARCHAR);

		Condition allowed = state.eq(PUBLIC);

		Integer userId = user == null ? null : user.getId();
		if (userId != null && userId != -1000)
		{
			Condition permitted = DSL.exists(DSL.selectOne()
												.from(PERMISSIONS)
												.leftJoin(USERGROUPMEMBERS).on(USERGROUPMEMBERS.USERGROUP_ID.eq(PERMISSIONS_GROUP_ID))
												.where(PERMISSIONS_FILERESOURCE_ID.eq(id))
												.and(PERMISSIONS_USER_ID.eq(userId).or(USERGROUPMEMBERS.USER_ID.eq(userId))
													 // the preset group Registered Users: every signed-in user
													 .or(CousinRegisteredUsers.grants(PERMISSIONS_GROUP_ID, user))));

			allowed = allowed.or(state.eq(HIDDEN).and(createdBy.eq(userId)))
							 .or(state.eq(PRIVATE).and(permitted));
		}

		// Linked to datasets: the datasets of the user decide (as the datasets themselves, DatasetTableResource)
		Table<?> links = DSL.table(DSL.name("datasetfileresources")).as("cousin_dfr");
		Field<Integer> linkResource = DSL.field(DSL.name("cousin_dfr", "fileresource_id"), SQLDataType.INTEGER);
		Field<Integer> linkDataset = DSL.field(DSL.name("cousin_dfr", "dataset_id"), SQLDataType.INTEGER);
		Condition linked = DSL.exists(DSL.selectOne().from(links).where(linkResource.eq(id)));
		Condition datasetRule = (userId == null || userId == -1000) ? VIEW_TABLE_DATASETS.DATASET_STATE.eq(PUBLIC) : DatasetTableResource.getVisibilityCondition(DSL.using(SQLDialect.MYSQL), user);
		// Every dataset of the resource seen by the user (its state is the most restricted one of theirs)
		Condition datasetSeen = DSL.notExists(DSL.selectOne()
												 .from(links)
												 .join(VIEW_TABLE_DATASETS).on(VIEW_TABLE_DATASETS.DATASET_ID.eq(linkDataset))
												 .where(linkResource.eq(id))
												 .and(DSL.not(datasetRule)));

		return DSL.exists(DSL.selectOne()
							 .from(resource)
							 .join(states).on(statesId.eq(stateId))
							 .where(id.eq(fileresourceId))
							 .and(linked.and(datasetSeen).or(DSL.not(linked).and(allowed))));
	}

	/**
	 * Editing or deleting a resource (or a dataset): its creator and the administrators; one without creator (made before
	 * the creators were kept): the administrators only
	 */
	public static boolean canEdit(AuthenticationFilter.UserDetails user, Integer createdBy)
	{
		if (user == null)
			return false;
		if (user.isAtLeast(UserType.ADMIN))
			return true;
		return createdBy != null && Objects.equals(createdBy, user.getId());
	}

	/** The creator of a resource (null: none, or no such resource) */
	public static Integer getCreatedBy(DSLContext context, Integer fileresourceId)
	{
		return context.select(CREATED_BY)
					  .from(DSL.table(DSL.name("fileresources")))
					  .where(DSL.field(DSL.name("fileresources", "id"), SQLDataType.INTEGER).eq(fileresourceId))
					  .fetchOne(0, Integer.class);
	}

	/**
	 * The resources linked to datasets get the state in force of their datasets (an embargo counts, see
	 * CousinDatasetEmbargo; the most restricted one: hidden 3, private 2,
	 * public 1, the ids of datasetstates) and, without creator, the creator of one of them. Run at the start of the
	 * server, after an import, after a dataset or a resource is saved.
	 */
	public static void syncWithDatasets(DSLContext context)
	{
		try
		{
			context.execute("UPDATE `fileresources` f JOIN (SELECT dfr.`fileresource_id` AS id, MAX(" + CousinDatasetEmbargo.STATE_IN_FORCE_SQL.replace("`datasets`.", "d.") + ") AS state, MIN(d.`created_by`) AS creator FROM `datasetfileresources` dfr JOIN `datasets` d ON d.`id` = dfr.`dataset_id` GROUP BY dfr.`fileresource_id`) x ON x.id = f.`id` SET f.`fileresourcestate_id` = x.state, f.`created_by` = COALESCE(f.`created_by`, x.creator) WHERE f.`fileresourcestate_id` <> x.state OR (f.`created_by` IS NULL AND x.creator IS NOT NULL)");
		}
		catch (Exception e)
		{
			e.printStackTrace();
		}
	}

	/** The id of a state (public, private, hidden); null when unknown */
	public static Integer getStateId(DSLContext context, String state)
	{
		if (StringUtils.isEmpty(state))
			return null;

		return context.select(DSL.field(DSL.name("id"), SQLDataType.INTEGER))
					  .from(DSL.table(DSL.name("datasetstates")))
					  .where(DSL.field(DSL.name("name"), SQLDataType.VARCHAR).eq(state.trim().toLowerCase(Locale.ROOT)))
					  .fetchOne(0, Integer.class);
	}

	/** A resource with its state and creator (the columns of the view the codegen pojo doesn't know) */
	public static class Fileresource extends ViewTableFileresources
	{
		private String  fileresourceState;
		private Integer fileresourceCreatedBy;

		public String getFileresourceState()
		{
			return fileresourceState;
		}

		public void setFileresourceState(String fileresourceState)
		{
			this.fileresourceState = fileresourceState;
		}

		public Integer getFileresourceCreatedBy()
		{
			return fileresourceCreatedBy;
		}

		public void setFileresourceCreatedBy(Integer fileresourceCreatedBy)
		{
			this.fileresourceCreatedBy = fileresourceCreatedBy;
		}
	}

	/** Adding or removing the permissions of users or user groups on a resource */
	public static class PermissionRequest
	{
		private Integer   fileresourceId;
		private Boolean   addOperation;
		private Integer[] userIds;
		private Integer[] groupIds;

		public Integer getFileresourceId()
		{
			return fileresourceId;
		}

		public void setFileresourceId(Integer fileresourceId)
		{
			this.fileresourceId = fileresourceId;
		}

		public Boolean getAddOperation()
		{
			return addOperation;
		}

		public void setAddOperation(Boolean addOperation)
		{
			this.addOperation = addOperation;
		}

		public Integer[] getUserIds()
		{
			return userIds;
		}

		public void setUserIds(Integer[] userIds)
		{
			this.userIds = userIds;
		}

		public Integer[] getGroupIds()
		{
			return groupIds;
		}

		public void setGroupIds(Integer[] groupIds)
		{
			this.groupIds = groupIds;
		}
	}
}
