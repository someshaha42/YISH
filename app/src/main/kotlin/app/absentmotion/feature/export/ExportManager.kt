package app.absentmotion.feature.export

import app.absentmotion.feature.navigation.ExportLaunchArgs

class ExportManager {
    var currentArgs: ExportLaunchArgs? = null
        private set

    fun bind(args: ExportLaunchArgs) {
        currentArgs = args
    }
}
