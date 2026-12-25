package com.birmessenger.protocol.irc

import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.Date
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext

sealed interface IrcSlashCommand {
    data class Raw(
        val line: String,
    ) : IrcSlashCommand

    data class Action(
        val target: String,
        val text: String,
    ) : IrcSlashCommand

    data class Privmsg(
        val target: String,
        val text: String,
    ) : IrcSlashCommand

    data class Error(
        val message: String,
    ) : IrcSlashCommand
}

/**
 * Parses common IRC slash commands (/me, /join, /part, /nick, /topic, /mode, /kick, /ban,
 * /whois, /msg, /notice, /away, /bouncer list|add|del).
 */
object IrcSlashCommandParser {
    fun parse(
        input: String,
        activeTarget: String,
    ): IrcSlashCommand? {
        val trimmed = input.trim()
        if (!trimmed.startsWith('/')) return null
        val space = trimmed.indexOf(' ')
        val cmd = (if (space == -1) trimmed.substring(1) else trimmed.substring(1, space)).lowercase()
        val args = if (space == -1) "" else trimmed.substring(space + 1).trim()
        return parseChannelCmd(cmd, args, activeTarget)
            ?: parseMessagingCmd(cmd, args, activeTarget)
            ?: if (cmd == "bouncer") parseBouncer(args) else IrcSlashCommand.Error("Unknown slash command: /$cmd")
    }

    private fun parseChannelCmd(
        cmd: String,
        args: String,
        activeTarget: String,
    ): IrcSlashCommand? =
        when (cmd) {
            "join" ->
                if (args.isBlank()) {
                    IrcSlashCommand.Error("Usage: /join #channel")
                } else {
                    IrcSlashCommand.Raw("JOIN $args")
                }
            "part" -> IrcSlashCommand.Raw("PART ${args.ifBlank { activeTarget }}")
            "nick" ->
                if (args.isBlank()) IrcSlashCommand.Error("Usage: /nick newnick") else IrcSlashCommand.Raw("NICK $args")
            "topic" ->
                IrcSlashCommand.Raw(if (args.isBlank()) "TOPIC $activeTarget" else "TOPIC $activeTarget :$args")
            "mode" ->
                IrcSlashCommand.Raw(if (args.isBlank()) "MODE $activeTarget" else "MODE $activeTarget $args")
            "kick" -> parseKick(activeTarget, args)
            "ban" ->
                if (args.isBlank()) {
                    IrcSlashCommand.Error("Usage: /ban mask")
                } else {
                    IrcSlashCommand.Raw("MODE $activeTarget +b $args")
                }
            "whois" ->
                if (args.isBlank()) IrcSlashCommand.Error("Usage: /whois nick") else IrcSlashCommand.Raw("WHOIS $args")
            else -> null
        }

    private fun parseKick(
        activeTarget: String,
        args: String,
    ): IrcSlashCommand {
        val parts = args.split(' ', limit = 2)
        if (parts.first().isBlank()) return IrcSlashCommand.Error("Usage: /kick nick [reason]")
        val reason = parts.getOrNull(1)?.let { " :$it" }.orEmpty()
        return IrcSlashCommand.Raw("KICK $activeTarget ${parts[0]}$reason")
    }

    private fun parseMessagingCmd(
        cmd: String,
        args: String,
        activeTarget: String,
    ): IrcSlashCommand? =
        when (cmd) {
            "me" -> IrcSlashCommand.Action(activeTarget, args)
            "away" -> IrcSlashCommand.Raw(if (args.isBlank()) "AWAY" else "AWAY :$args")
            "msg", "query" -> {
                val parts = args.split(' ', limit = 2)
                if (parts.size < 2) {
                    IrcSlashCommand.Error("Usage: /$cmd target message")
                } else {
                    IrcSlashCommand.Privmsg(parts[0], parts[1])
                }
            }
            "notice" -> {
                val parts = args.split(' ', limit = 2)
                if (parts.size < 2) {
                    IrcSlashCommand.Error("Usage: /notice target message")
                } else {
                    IrcSlashCommand.Raw("NOTICE ${parts[0]} :${parts[1]}")
                }
            }
            else -> null
        }

    private fun parseBouncer(args: String): IrcSlashCommand {
        val parts = args.split(' ')
        return when (parts.firstOrNull()?.lowercase()) {
            "list", "listnetworks", null, "" -> IrcSlashCommand.Raw("BOUNCER LISTNETWORKS")
            "add" -> {
                val addr =
                    parts.getOrNull(1)
                        ?: return IrcSlashCommand.Error("Usage: /bouncer add ircs://host:port [name]")
                val name = parts.getOrNull(2)?.let { " name=$it" }.orEmpty()
                IrcSlashCommand.Raw("BOUNCER ADDNETWORK addr=$addr$name")
            }
            "del" -> {
                val id = parts.getOrNull(1) ?: return IrcSlashCommand.Error("Usage: /bouncer del netid")
                IrcSlashCommand.Raw("BOUNCER DELNETWORK $id")
            }
            else -> IrcSlashCommand.Error("Usage: /bouncer list|add|del")
        }
    }
}

object IrcHighlightMatcher {
    fun isMentioned(
        body: String,
        ownNick: String,
        extraKeywords: Set<String> = emptySet(),
    ): Boolean {
        val lower = body.lowercase()
        val targets = (extraKeywords + ownNick).filter { it.isNotBlank() }.map { it.lowercase() }
        return targets.any { kw ->
            Regex("(^|[^a-z0-9_])${Regex.escape(kw)}([^a-z0-9_]|$)").containsMatchIn(lower)
        }
    }

    fun completeNick(
        prefix: String,
        members: Collection<String>,
    ): List<String> {
        val clean = prefix.trim().lowercase()
        if (clean.isEmpty()) return members.sorted().take(MAX_COMPLETIONS)
        return members.filter { it.lowercase().startsWith(clean) }.sorted().take(MAX_COMPLETIONS)
    }

    private const val MAX_COMPLETIONS = 12
}

data class IrcBatch(
    val ref: String,
    val type: String,
    val params: List<String>,
    val messages: MutableList<IrcMessage> = mutableListOf(),
)

class IrcBatchAccumulator {
    private val open = mutableMapOf<String, IrcBatch>()

    @Synchronized
    fun onBatchStart(msg: IrcMessage) {
        val ref = msg.params.firstOrNull()?.removePrefix("+") ?: return
        val type = msg.params.getOrNull(1).orEmpty()
        open[ref] = IrcBatch(ref = ref, type = type, params = msg.params.drop(2))
    }

    @Synchronized
    fun onBatchEnd(msg: IrcMessage): IrcBatch? {
        val ref = msg.params.firstOrNull()?.removePrefix("-") ?: return null
        return open.remove(ref)
    }

    @Synchronized
    fun tryAppend(msg: IrcMessage): Boolean {
        val ref = msg.tags["batch"] ?: return false
        val batch = open[ref] ?: return false
        batch.messages += msg
        return true
    }

    fun parseSojuNetwork(msg: IrcMessage): Pair<String, String>? {
        if (msg.command != "BOUNCER" || msg.params.firstOrNull()?.uppercase() != "NETWORK") return null
        val netId = msg.params.getOrNull(1) ?: return null
        val attrs = msg.params.getOrNull(2).orEmpty()
        val name =
            attrs
                .split(';')
                .mapNotNull { kv ->
                    val eq = kv.indexOf('=')
                    if (eq <= 0) null else kv.substring(0, eq) to kv.substring(eq + 1)
                }.toMap()["name"] ?: netId
        return netId to name
    }
}

data class IrcChannelMember(
    val nick: String,
    val prefixes: String = "",
    val account: String? = null,
    val realName: String? = null,
    val awayMessage: String? = null,
)

data class IrcChannelState(
    val name: String,
    val topic: String = "",
    val modes: String = "",
    val members: Map<String, IrcChannelMember> = emptyMap(),
)

class IrcChannelTracker {
    private val channels = ConcurrentHashMap<String, IrcChannelState>()

    fun snapshot(channel: String): IrcChannelState =
        channels[channel.lowercase()] ?: IrcChannelState(name = channel)

    fun setTopic(
        channel: String,
        topic: String,
    ) {
        val key = channel.lowercase()
        val cur = channels[key] ?: IrcChannelState(name = channel)
        channels[key] = cur.copy(topic = topic)
    }

    fun setModes(
        channel: String,
        modeSpec: String,
    ) {
        val key = channel.lowercase()
        val cur = channels[key] ?: IrcChannelState(name = channel)
        channels[key] = cur.copy(modes = modeSpec)
    }

    fun addOrUpdateMember(
        channel: String,
        member: IrcChannelMember,
    ) {
        val key = channel.lowercase()
        val cur = channels[key] ?: IrcChannelState(name = channel)
        val nextMembers = cur.members.toMutableMap()
        nextMembers[member.nick.lowercase()] = member
        channels[key] = cur.copy(members = nextMembers)
    }

    fun removeMember(
        channel: String,
        nick: String,
    ) {
        val key = channel.lowercase()
        val cur = channels[key] ?: return
        channels[key] = cur.copy(members = cur.members - nick.lowercase())
    }

    fun renameNick(
        oldNick: String,
        newNick: String,
    ) {
        val oldKey = oldNick.lowercase()
        channels.replaceAll { _, state ->
            val m = state.members[oldKey] ?: return@replaceAll state
            state.copy(members = (state.members - oldKey) + (newNick.lowercase() to m.copy(nick = newNick)))
        }
    }

    fun setAway(
        nick: String,
        awayMessage: String?,
    ) {
        val key = nick.lowercase()
        channels.replaceAll { _, state ->
            val m = state.members[key] ?: return@replaceAll state
            state.copy(members = state.members + (key to m.copy(awayMessage = awayMessage)))
        }
    }

    fun setAccount(
        nick: String,
        accountName: String?,
    ) {
        val key = nick.lowercase()
        channels.replaceAll { _, state ->
            val m = state.members[key] ?: return@replaceAll state
            state.copy(members = state.members + (key to m.copy(account = accountName)))
        }
    }

    fun setRealName(
        nick: String,
        realName: String,
    ) {
        val key = nick.lowercase()
        channels.replaceAll { _, state ->
            val m = state.members[key] ?: return@replaceAll state
            state.copy(members = state.members + (key to m.copy(realName = realName)))
        }
    }
}

/**
 * Pure-JVM X.509 RSA-2048 client certificate generator for SASL EXTERNAL (`:protocol:irc` has zero Android deps).
 */
object IrcClientCertHelper {
    private const val RSA_BITS = 2048
    private const val DAY_MS = 24L * 60L * 60L * 1000L
    private const val TEN_YEARS_MS = 3650L * DAY_MS
    private const val SERIAL_BITS = 128

    fun generatePkcs12(
        nick: String,
        password: CharArray,
    ): ByteArray {
        val kpg = KeyPairGenerator.getInstance("RSA").apply { initialize(RSA_BITS, SecureRandom()) }
        val pair = kpg.generateKeyPair()
        val now = System.currentTimeMillis()
        val subject = X500Name("CN=${nick.ifBlank { "BirMessengerIRC" }}")
        val builder =
            JcaX509v3CertificateBuilder(
                subject,
                BigInteger(SERIAL_BITS, SecureRandom()).abs().max(BigInteger.ONE),
                Date(now - DAY_MS),
                Date(now + TEN_YEARS_MS),
                subject,
                pair.public,
            )
        val signer = JcaContentSignerBuilder("SHA256withRSA").build(pair.private)
        val cert: X509Certificate = JcaX509CertificateConverter().getCertificate(builder.build(signer))
        val ks = KeyStore.getInstance("PKCS12").apply { load(null, password) }
        ks.setKeyEntry("irc-client", pair.private, password, arrayOf(cert))
        return ByteArrayOutputStream().use { out ->
            ks.store(out, password)
            out.toByteArray()
        }
    }

    fun buildSslContextWithClientCert(
        pkcs12Bytes: ByteArray,
        password: CharArray,
    ): SSLContext {
        val ks = KeyStore.getInstance("PKCS12").apply { load(ByteArrayInputStream(pkcs12Bytes), password) }
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(ks, password) }
        return SSLContext.getInstance("TLS").apply { init(kmf.keyManagers, null, SecureRandom()) }
    }
}
