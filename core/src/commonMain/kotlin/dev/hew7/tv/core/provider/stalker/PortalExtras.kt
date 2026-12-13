package dev.hew7.tv.core.provider.stalker

/** A message the provider sent to the box through its portal (shown once). */
class PortalMessage(val id: String, val text: String)

/** What a portal tells about the subscription; each part null when it doesn't say. */
class PortalAccount(val plan: String?, val accountNumber: String?, val expiresAt: Long?)

/** One of the languages a portal offers. */
class PortalLanguage(val code: String, val name: String, val selected: Boolean)

/** A programme in a portal's TV Archive (times in seconds since 1970); only [playable] ones are in the archive. */
class ArchiveProgramme(val id: String, val title: String, val start: Long, val stop: Long, val playable: Boolean, val description: String?)
