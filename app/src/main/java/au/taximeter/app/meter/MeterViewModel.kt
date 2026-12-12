package au.taximeter.app.meter

import android.app.Application
import androidx.lifecycle.AndroidViewModel

/**
 * Gives the meter screen the app's one [MeterController]. The trip itself lives in the controller, not
 * here, so it carries on when this screen goes away (app minimised, screen off, activity recreated).
 */
class MeterViewModel(application: Application) : AndroidViewModel(application) {
    val meter: MeterController = MeterController.get(application)
}
