package core.auth

import core.ServerConstants
import core.storage.AccountStorageProvider
import core.storage.InMemoryStorageProvider
import core.storage.SQLStorageProvider
import core.api.log
import core.tools.Log

object Auth {
    lateinit var authenticator: AuthProvider<*>
    lateinit var storageProvider: AccountStorageProvider

    fun configure() {
        storageProvider = if (ServerConstants.PERSIST_ACCOUNTS)
            SQLStorageProvider()
        else
            InMemoryStorageProvider()

        authenticator = if (ServerConstants.USE_AUTH)
            ProductionAuthenticator().also { it.configureFor(storageProvider) }
        else {
            log(Auth::class.java, Log.WARN, "================ SECURITY WARNING ================")
            log(Auth::class.java, Log.WARN, "use_auth = false: authentication is DISABLED. Any client can log in as any username with any password.")
            if (ServerConstants.NOAUTH_DEFAULT_ADMIN)
                log(Auth::class.java, Log.WARN, "noauth_default_admin = true: new accounts are granted ADMINISTRATOR rights. Do NOT expose this server to an untrusted network.")
            log(Auth::class.java, Log.WARN, "=================================================")
            DevelopmentAuthenticator().also { it.configureFor(storageProvider) }
        }
    }
}