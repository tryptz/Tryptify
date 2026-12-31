package java.security.spec

interface AlgorithmParameterSpec
interface KeySpec
class InvalidKeySpecException(message: String? = null, cause: Throwable? = null) : java.security.GeneralSecurityException(message, cause)
class InvalidParameterSpecException(message: String? = null) : java.security.GeneralSecurityException(message)
