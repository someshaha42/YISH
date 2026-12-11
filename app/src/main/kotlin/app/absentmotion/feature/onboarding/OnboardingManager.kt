package app.absentmotion.feature.onboarding

import app.absentmotion.library.AppSettings
import app.absentmotion.ui.onboarding.FirstRun
import app.absentmotion.ui.onboarding.ONBOARDING_DONE

class OnboardingManager(val settings: AppSettings) {
    fun resolveFirstRun(forcedStep: String?): FirstRun? = FirstRun.of(settings, forcedStep)

    fun markCompleted() {
        settings.onboarding = ONBOARDING_DONE
    }
}
