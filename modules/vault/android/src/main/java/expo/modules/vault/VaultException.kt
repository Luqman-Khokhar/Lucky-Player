package expo.modules.vault

/** Messages are shown to the user, so they never carry a file name or path. */
class VaultException(val code: String, message: String) : Exception(message)
