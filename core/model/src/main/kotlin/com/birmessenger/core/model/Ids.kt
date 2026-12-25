package com.birmessenger.core.model

import kotlinx.serialization.Serializable

@Serializable
@JvmInline
value class IdentityId(
    val value: String,
)

@Serializable
@JvmInline
value class AccountId(
    val value: String,
)

@Serializable
@JvmInline
value class GroupId(
    val value: String,
)

@Serializable
@JvmInline
value class PersonId(
    val value: String,
)

@Serializable
@JvmInline
value class AddressId(
    val value: String,
)

@Serializable
@JvmInline
value class ConversationId(
    val value: String,
)

@Serializable
@JvmInline
value class MessageId(
    val value: String,
)

@Serializable
@JvmInline
value class AttachmentId(
    val value: String,
)

@Serializable
@JvmInline
value class CallId(
    val value: String,
)
