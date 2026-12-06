package pl.grabiec.e60launcher

import android.app.Activity
import android.content.Intent
import android.os.Bundle

/**
 * Niewidoczna aktywność na podpięcie CANable (filtr USB w manifeście). Dzięki niej system pyta
 * o zgodę na USB raz („zawsze otwieraj”) i nie wyciąga launchera na wierzch przy każdym starcie radia.
 * Tylko budzi KCanLink w działającym launcherze i od razu się zamyka.
 */
class UsbAttachActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        sendBroadcast(Intent(KCanLink.ACTION_PERM).setPackage(packageName))
        finish()
    }
}
