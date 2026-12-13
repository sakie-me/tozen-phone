# Changelog

## 0.2.0 (unreleased)

### Renamed
- **Saku Phone is now Tozen Phone**, part of the Tozen family with Tozen Home. New icon, new app ID (`app.tozen.phone`): it installs as a new app. Contacts and call history are kept by Android; options start over.

### New
- **Themes:** Ink, Night, Amber and Paper (a light theme), chosen from tiles in OPTIONS, and shared with Tozen Home if you want.
- **Address** on the contact card, with **Show on map** (opens your default maps app).
- **Birthday** on the contact card.
- **Website links** saved in a contact are shown with their networks, and recognised when possible (SoundCloud, Bluesky, Instagram...). Others are listed as WEB.
- **Edit address, website and birthday** directly in Tozen Phone's contact editor.
- **Viber and Threema** join WhatsApp, Signal and Telegram in the messaging section (not tested on a real phone yet).
- **Discord and VRChat:** if you save the user ID instead of the username (a long number for Discord, `usr_...` for VRChat), Open goes straight to their profile. With a username, Tozen Phone copies it and opens the app, ready to paste.
- **Decline telemarketing** (off by default): French telemarketing numbers and spoofed numbers go to voicemail, never your contacts. An unknown caller from a French telemarketing range shows LIKELY TELEMARKETING on the call screen and in Recents; a number that failed the carrier check shows SPOOFED NUMBER. See [TESTING.md](TESTING.md).
- **Long text scrolls slowly** (email addresses, addresses, names) instead of being cut off. On the contact list, only the highlighted row moves. Turned off when animations are off in Android settings.

### Changed
- At first launch, Tozen Phone asks to become your default phone app, then to screen calls. Both are needed for the call screen and the filter.
- Phone numbers now say **MESSAGE** and **CALL**, like messaging apps.
- Tapping an email address opens your mail app. The Open button next to it is gone.
- A theme received from Tozen Home is applied in the background, with no flicker when you come back.
