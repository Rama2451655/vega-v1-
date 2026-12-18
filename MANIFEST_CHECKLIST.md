# AndroidManifest checklist for call controls
Your zip did not include AndroidManifest.xml, so check these exist:

Permissions:
  ANSWER_PHONE_CALLS, CALL_PHONE, READ_PHONE_STATE, READ_CONTACTS, READ_CALL_LOG,
  MODIFY_AUDIO_SETTINGS, SYSTEM_ALERT_WINDOW

In-call service (hold / swap / merge / video / reliable mute + speaker need this, and the app must be the
default phone app: Settings > Apps > Default apps > Phone app):

<service
    android:name=".service.NexaInCallService"
    android:exported="true"
    android:permission="android.permission.BIND_INCALL_SERVICE">
    <meta-data android:name="android.telecom.IN_CALL_SERVICE_UI" android:value="true" />
    <meta-data android:name="android.telecom.IN_CALL_SERVICE_RINGING" android:value="false" />
    <intent-filter>
        <action android:name="android.telecom.InCallService" />
    </intent-filter>
</service>

The default-phone-app role also needs an activity that handles ACTION_DIAL (tel:) and ACTION_VIEW.

WhatsApp calls need two switches turned on by the user (no manifest change):
  - Notification access for the app (Settings > Notifications > Device & app notifications)
  - The app's Accessibility service

Call-limit fixes in this version (see CHANGES_CALLS.md)

Companion mode privacy (add to AndroidManifest.xml <application>):
  android:allowBackup="false"
  android:dataExtractionRules="@xml/no_backup_rules"   (Android 12+; file below)
  android:fullBackupContent="false"

res/xml/no_backup_rules.xml:
<?xml version="1.0" encoding="utf-8"?>
<data-extraction-rules>
    <cloud-backup><exclude domain="sharedpref" path="."/><exclude domain="database" path="."/></cloud-backup>
    <device-transfer><exclude domain="sharedpref" path="."/><exclude domain="database" path="."/></device-transfer>
</data-extraction-rules>
