package com.hfcaller

internal data class AccountProfile(val displayName: String, val discoverable: Boolean, val revision: Long, val avatar:String="initials")

internal object AccountProfilePolicy {
    private const val MAX_REVISION = 9007199254740991L
    val avatars=listOf("initials","circle","star","shield","leaf","sun")
    fun avatarGlyph(avatar:String,name:String):String {
        require(avatar in avatars)
        return when(avatar){
            "circle"->"●"
            "star"->"★"
            "shield"->"🛡"
            "leaf"->"🍃"
            "sun"->"☀"
            else->{
                val trimmed=name.trim()
                val cp=if(trimmed.isEmpty())0 else trimmed.codePointAt(0)
                if(cp==0 || Character.isISOControl(cp) || cp in 0xd800..0xdfff ||
                    Character.getType(cp)==Character.FORMAT.toInt())"?" else String(Character.toChars(cp))
            }
        }
    }
    fun validateEnvelope(profile: AccountProfile) {
        val name = profile.displayName
        require(name.codePointCount(0, name.length) in 1..100)
        require(profile.revision in 0L..MAX_REVISION)
        require(profile.avatar in avatars)
    }

    fun validate(profile: AccountProfile) {
        validateEnvelope(profile)
        val name = profile.displayName
        require(name == name.trim())
        var index = 0
        while (index < name.length) {
            val cp = name.codePointAt(index)
            require(!Character.isISOControl(cp) && cp !in 0xd800..0xdfff &&
                cp !in setOf(0x061c, 0x200e, 0x200f) && cp !in 0x202a..0x202e && cp !in 0x2066..0x2069)
            index += Character.charCount(cp)
        }
    }
}
