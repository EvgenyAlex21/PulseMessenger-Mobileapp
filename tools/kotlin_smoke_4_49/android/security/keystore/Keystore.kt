package android.security.keystore
import java.security.spec.AlgorithmParameterSpec
class KeyGenParameterSpec : AlgorithmParameterSpec {
    class Builder(val alias:String, val purposes:Int) {
        fun setBlockModes(vararg modes:String)=this
        fun setEncryptionPaddings(vararg pads:String)=this
        fun setKeySize(size:Int)=this
        fun setRandomizedEncryptionRequired(v:Boolean)=this
        fun setUserAuthenticationRequired(v:Boolean)=this
        fun setDigests(vararg digests:String)=this
        fun build()=KeyGenParameterSpec()
    }
}
object KeyProperties {
    const val KEY_ALGORITHM_AES="AES"
    const val KEY_ALGORITHM_HMAC_SHA256="HmacSHA256"
    const val PURPOSE_ENCRYPT=1
    const val PURPOSE_DECRYPT=2
    const val PURPOSE_SIGN=4
    const val BLOCK_MODE_GCM="GCM"
    const val ENCRYPTION_PADDING_NONE="NoPadding"
    const val DIGEST_SHA256="SHA-256"
}
