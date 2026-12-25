package app.opeka.core.ftms

/** What the app needs from Fitness Machine Feature (`2ACC`): 4 bytes of features, then 4 of target settings. */
data class MachineFeatures(val supportsPowerTarget: Boolean) {
    companion object {
        private const val LENGTH = 8
        private const val TARGET_SETTINGS_OFFSET = 4
        private const val POWER_TARGET_BIT = 3

        /** Returns null if the value is too short. */
        fun parse(bytes: ByteArray): MachineFeatures? {
            if (bytes.size < LENGTH) return null
            return MachineFeatures((bytes.uint8(TARGET_SETTINGS_OFFSET) shr POWER_TARGET_BIT) and 1 == 1)
        }
    }
}
