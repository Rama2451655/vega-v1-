# Riya -> Vega rename

- Package and applicationId: com.riya.assistant -> com.vega.assistant (folders moved to com/vega)
- Classes/files: RiyaViewModel, RiyaScreens, RiyaApplication, RiyaDatabase, RiyaVoiceForegroundService, RiyaSettings, RiyaTheme -> Vega*
- Saved chat rows with sender "riya" still show correctly (anything not "user" is treated as the assistant)
- Kept on purpose: the old-name list in SettingsDataStore.kt, so a saved "Riya" name/wake phrase converts to "Vega"

Do these in files that are NOT in the zip:
- AndroidManifest.xml: .RiyaApplication -> .VegaApplication, .service.RiyaVoiceForegroundService -> .service.VegaVoiceForegroundService,
  theme @style/Theme.Riya (if any) -> Theme.Vega, app label "Riya" -> "Vega"
- res/values/strings.xml (app_name) and res/values/themes.xml
- proguard-rules.pro: any com.riya.assistant rule -> com.vega.assistant
Because applicationId changed, Android treats this as a new app: uninstall the old build first (its data does not carry over).
