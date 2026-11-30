# Vybe privacy policy

_Last updated: 30 November 2026_

Vybe is a video and music player for your own Plex Media Server. This page explains what information it handles.

## What Vybe collects

**Nothing.** Vybe has no ads, no analytics and no tracking of any kind. The developer receives no information about you or how you use the app. Crash reports and logs, if you keep them, stay on your TV device (see below) and are never sent anywhere.

## Where Vybe connects

Vybe only connects to:

- **Your Plex Media Server**, to show and play your films, shows, music and photos.
- **plex.tv**, operated by Plex, Inc., when you sign in with your Plex account, to find your servers and to switch between Plex Home users. Plex's own privacy policy applies to your Plex account.
- **Phones on your home network**, if Settings → Control from your phone is on (the default). Vybe listens on your local network (port 32500) so the Plex app can find it and send it things to play, and tells your Plex account it is a player. It can be turned off in Settings.
- **Seerr or Home Assistant**, only if you set them up yourself in Settings.
- **GitHub** (api.github.com and github.com), to see whether a newer version of Vybe exists and to download it if you choose to install it. This is a plain request for the latest release; nothing about you or your library is included. Turn off Settings → Check for updates automatically to stop the daily check.

## What is stored on your device

Vybe keeps these on your TV device only, inside the app's private storage:

- Your Plex sign-in, as the access keys Plex issues. Vybe never sees or stores your Plex password.
- Your settings and layout choices.
- Saved copies of pictures and your Home screen, so the app opens quickly.
- Crash reports (on by default) and a debug log (off by default), in the app's own folder on the device. Settings → View logs shows them and can delete them.
- Plex Home PINs, only if you tick "Remember PIN on this TV". These are encrypted with a key held in the device's secure keystore.

None of this is backed up or sent anywhere. Uninstalling Vybe deletes all of it. Settings → Plex sign-in signs you out, and Settings → Saved PINs forgets all saved PINs.

## Children

Vybe is not directed at children and collects no information from anyone. What can be watched is controlled by your Plex server and your Plex Home user settings.

## Changes

Any changes to this policy will be published on this page.

## Contact

Questions about this policy: open an issue at https://github.com/Val-ix/vybe-tv/issues
