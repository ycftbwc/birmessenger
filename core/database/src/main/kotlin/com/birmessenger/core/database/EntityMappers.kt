package com.birmessenger.core.database

import com.birmessenger.core.model.Account
import com.birmessenger.core.model.AccountId
import com.birmessenger.core.model.AddressId
import com.birmessenger.core.model.Attachment
import com.birmessenger.core.model.AttachmentId
import com.birmessenger.core.model.AttachmentKind
import com.birmessenger.core.model.CallId
import com.birmessenger.core.model.CallRecord
import com.birmessenger.core.model.ConnectionState
import com.birmessenger.core.model.Conversation
import com.birmessenger.core.model.ConversationId
import com.birmessenger.core.model.ConversationKind
import com.birmessenger.core.model.FallbackMode
import com.birmessenger.core.model.Group
import com.birmessenger.core.model.GroupId
import com.birmessenger.core.model.Identity
import com.birmessenger.core.model.IdentityId
import com.birmessenger.core.model.Message
import com.birmessenger.core.model.MessageDirection
import com.birmessenger.core.model.MessageId
import com.birmessenger.core.model.MessageStatus
import com.birmessenger.core.model.Person
import com.birmessenger.core.model.PersonAddress
import com.birmessenger.core.model.PersonId
import com.birmessenger.core.model.ProtocolType
import com.birmessenger.core.model.Reaction
import com.birmessenger.core.model.SecurityLevel
import com.birmessenger.core.model.UnifiedTimelineItem
import com.birmessenger.core.model.VerificationState
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val mapperJson = Json { ignoreUnknownKeys = true }

fun IdentityEntity.toDomain(): Identity =
    Identity(
        id = IdentityId(id),
        displayName = displayName,
        avatarUri = avatarUri,
        colorSeed = colorSeed,
        isDefault = isDefault,
        settingsJson = settingsJson,
        createdAtMs = createdAtMs,
    )

fun Identity.toEntity(): IdentityEntity =
    IdentityEntity(
        id = id.value,
        displayName = displayName,
        avatarUri = avatarUri,
        colorSeed = colorSeed,
        isDefault = isDefault,
        settingsJson = settingsJson,
        createdAtMs = createdAtMs,
    )

fun AccountEntity.toDomain(): Account =
    Account(
        id = AccountId(id),
        identityId = IdentityId(identityId),
        protocol = ProtocolType.valueOf(protocol),
        label = label,
        address = address,
        serverHost = serverHost,
        enabled = enabled,
        state = ConnectionState.valueOf(state),
        secretRef = secretRef,
        configJson = configJson,
        createdAtMs = createdAtMs,
    )

fun Account.toEntity(): AccountEntity =
    AccountEntity(
        id = id.value,
        identityId = identityId.value,
        protocol = protocol.name,
        label = label,
        address = address,
        serverHost = serverHost,
        enabled = enabled,
        state = state.name,
        secretRef = secretRef,
        configJson = configJson,
        createdAtMs = createdAtMs,
    )

fun GroupEntity.toDomain(): Group =
    Group(
        id = GroupId(id),
        identityId = IdentityId(identityId),
        name = name,
        colorHex = colorHex,
        iconName = iconName,
        defaultPriority = mapperJson.decodeFromString<List<ProtocolType>>(defaultPriorityJson),
        sortOrder = sortOrder,
    )

fun Group.toEntity(): GroupEntity =
    GroupEntity(
        id = id.value,
        identityId = identityId.value,
        name = name,
        colorHex = colorHex,
        iconName = iconName,
        defaultPriorityJson = mapperJson.encodeToString(defaultPriority),
        sortOrder = sortOrder,
    )

fun PersonEntity.toDomain(): Person =
    Person(
        id = PersonId(id),
        identityId = IdentityId(identityId),
        displayName = displayName,
        avatarUri = avatarUri,
        notes = notes,
        pinned = pinned,
        fallbackMode = FallbackMode.valueOf(fallbackMode),
        createdAtMs = createdAtMs,
        updatedAtMs = updatedAtMs,
    )

fun Person.toEntity(): PersonEntity =
    PersonEntity(
        id = id.value,
        identityId = identityId.value,
        displayName = displayName,
        avatarUri = avatarUri,
        notes = notes,
        pinned = pinned,
        fallbackMode = fallbackMode.name,
        createdAtMs = createdAtMs,
        updatedAtMs = updatedAtMs,
    )

fun PersonAddressEntity.toDomain(): PersonAddress =
    PersonAddress(
        id = AddressId(id),
        personId = PersonId(personId),
        accountId = AccountId(accountId),
        protocol = ProtocolType.valueOf(protocol),
        nativeAddress = nativeAddress,
        displayLabel = displayLabel,
        priorityOrder = priorityOrder,
        verifiedState = VerificationState.valueOf(verifiedState),
        lastSeenAtMs = lastSeenAtMs,
    )

fun PersonAddress.toEntity(): PersonAddressEntity =
    PersonAddressEntity(
        id = id.value,
        personId = personId.value,
        accountId = accountId.value,
        protocol = protocol.name,
        nativeAddress = nativeAddress,
        displayLabel = displayLabel,
        priorityOrder = priorityOrder,
        verifiedState = verifiedState.name,
        lastSeenAtMs = lastSeenAtMs,
    )

fun ConversationEntity.toDomain(): Conversation =
    Conversation(
        id = ConversationId(id),
        identityId = IdentityId(identityId),
        accountId = AccountId(accountId),
        protocol = ProtocolType.valueOf(protocol),
        nativeConversationId = nativeConversationId,
        kind = ConversationKind.valueOf(kind),
        linkedPersonId = linkedPersonId?.let(::PersonId),
        title = title,
        avatarUri = avatarUri,
        pinned = pinned,
        mutedUntilMs = mutedUntilMs,
        unreadCount = unreadCount,
        lastMessageAtMs = lastMessageAtMs,
        lastMessagePreview = lastMessagePreview,
        encryptionLevel = SecurityLevel.valueOf(encryptionLevel),
        protocolMetadataJson = protocolMetadataJson,
    )

fun Conversation.toEntity(): ConversationEntity =
    ConversationEntity(
        id = id.value,
        identityId = identityId.value,
        accountId = accountId.value,
        protocol = protocol.name,
        nativeConversationId = nativeConversationId,
        kind = kind.name,
        linkedPersonId = linkedPersonId?.value,
        title = title,
        avatarUri = avatarUri,
        pinned = pinned,
        mutedUntilMs = mutedUntilMs,
        unreadCount = unreadCount,
        lastMessageAtMs = lastMessageAtMs,
        lastMessagePreview = lastMessagePreview,
        encryptionLevel = encryptionLevel.name,
        protocolMetadataJson = protocolMetadataJson,
    )

fun MessageEntity.toDomain(): Message =
    Message(
        id = MessageId(id),
        conversationId = ConversationId(conversationId),
        accountId = AccountId(accountId),
        protocol = ProtocolType.valueOf(protocol),
        nativeMessageId = nativeMessageId,
        direction = MessageDirection.valueOf(direction),
        senderAddress = senderAddress,
        senderDisplayName = senderDisplayName,
        bodyText = bodyText,
        bodyHtml = bodyHtml,
        replyToMessageId = replyToMessageId?.let(::MessageId),
        threadRootId = threadRootId,
        timestampMs = timestampMs,
        serverTimestampMs = serverTimestampMs,
        status = MessageStatus.valueOf(status),
        encryptionLevel = SecurityLevel.valueOf(encryptionLevel),
        isEdited = isEdited,
        isRetracted = isRetracted,
        errorCode = errorCode,
        protocolExtrasJson = protocolExtrasJson,
    )

fun Message.toEntity(): MessageEntity =
    MessageEntity(
        id = id.value,
        conversationId = conversationId.value,
        accountId = accountId.value,
        protocol = protocol.name,
        nativeMessageId = nativeMessageId,
        direction = direction.name,
        senderAddress = senderAddress,
        senderDisplayName = senderDisplayName,
        bodyText = bodyText,
        bodyHtml = bodyHtml,
        replyToMessageId = replyToMessageId?.value,
        threadRootId = threadRootId,
        timestampMs = timestampMs,
        serverTimestampMs = serverTimestampMs,
        status = status.name,
        encryptionLevel = encryptionLevel.name,
        isEdited = isEdited,
        isRetracted = isRetracted,
        errorCode = errorCode,
        protocolExtrasJson = protocolExtrasJson,
    )

fun CallRecordEntity.toDomain(): CallRecord =
    CallRecord(
        id = CallId(id),
        identityId = IdentityId(identityId),
        accountId = AccountId(accountId),
        protocol = ProtocolType.valueOf(protocol),
        conversationId = conversationId?.let(::ConversationId),
        linkedPersonId = linkedPersonId?.let(::PersonId),
        direction = MessageDirection.valueOf(direction),
        isVideo = isVideo,
        state = state,
        startedAtMs = startedAtMs,
        endedAtMs = endedAtMs,
        securityLevel = SecurityLevel.valueOf(securityLevel),
        sasFingerprint = sasFingerprint,
    )

fun CallRecord.toEntity(): CallRecordEntity =
    CallRecordEntity(
        id = id.value,
        identityId = identityId.value,
        accountId = accountId.value,
        protocol = protocol.name,
        conversationId = conversationId?.value,
        linkedPersonId = linkedPersonId?.value,
        direction = direction.name,
        isVideo = isVideo,
        state = state,
        startedAtMs = startedAtMs,
        endedAtMs = endedAtMs,
        securityLevel = securityLevel.name,
        sasFingerprint = sasFingerprint,
    )

fun ReactionEntity.toDomain(): Reaction =
    Reaction(
        messageId = MessageId(messageId),
        senderAddress = senderAddress,
        emoji = emoji,
        timestampMs = timestampMs,
    )

fun Reaction.toEntity(): ReactionEntity =
    ReactionEntity(
        messageId = messageId.value,
        senderAddress = senderAddress,
        emoji = emoji,
        timestampMs = timestampMs,
    )

fun AttachmentEntity.toDomain(): Attachment =
    Attachment(
        id = AttachmentId(id),
        messageId = MessageId(messageId),
        kind = AttachmentKind.valueOf(kind),
        localUri = localUri,
        remoteRefJson = remoteRefJson,
        mimeType = mimeType,
        fileName = fileName,
        sizeBytes = sizeBytes,
        durationMs = durationMs,
        thumbnailUri = thumbnailUri,
        encryptedMetaJson = encryptedMetaJson,
    )

fun Attachment.toEntity(): AttachmentEntity =
    AttachmentEntity(
        id = id.value,
        messageId = messageId.value,
        kind = kind.name,
        localUri = localUri,
        remoteRefJson = remoteRefJson,
        mimeType = mimeType,
        fileName = fileName,
        sizeBytes = sizeBytes,
        durationMs = durationMs,
        thumbnailUri = thumbnailUri,
        encryptedMetaJson = encryptedMetaJson,
    )

fun UnifiedMessageRow.toDomain(): UnifiedTimelineItem =
    UnifiedTimelineItem(
        message = message.toDomain(),
        conversationTitle = conversationTitle,
        linkedPersonId = linkedPersonId?.let(::PersonId),
    )
