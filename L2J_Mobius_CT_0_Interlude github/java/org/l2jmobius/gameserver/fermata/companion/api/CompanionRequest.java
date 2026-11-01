package org.l2jmobius.gameserver.fermata.companion.api;

/**
 * One decoded companion request. Fields that an operation does not carry are zero, false or null.
 * @param opId : Client-chosen non-zero id, echoed in the reply.
 * @param op : The operation.
 * @param ctrl : Ability only: ctrl held.
 * @param shift : Ability only: shift held.
 * @param captureId : Call, Dismiss, Release and Feed.
 * @param rosterRevision : Call and Release.
 * @param confirmName : Release only: the typed name.
 * @param skillId : Ability only.
 * @param petObjectId : Ability only: the active pet incarnation the client saw.
 * @param targetObjectId : Ability only: 0 means the owner's current target.
 * @param itemObjectId : Feed only.
 */
public record CompanionRequest(long opId, CompanionOp op, boolean ctrl, boolean shift, int captureId, long rosterRevision, String confirmName, int skillId, int petObjectId, int targetObjectId, int itemObjectId)
{
}
