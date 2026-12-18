# Tozen Phone

**A calm phone app, for people the phone wears out.**

![Tozen Phone](social-preview.png)

An unknown number rings at the worst moment. A telemarketer, again. Or maybe the doctor.

Tozen Phone replaces your phone app with something quieter. It can screen unknown callers without letting the phone ring, keeps a visible trace of every call it held back, and lets you answer with a text instead of picking up. Nothing is lost, nothing barges in.

It has no internet access. Your contacts and call history stay on your phone.

*Formerly Saku Phone.*

## Part of Tozen

**Tozen (当然)** is Japanese for "naturally, of course". It's the idea behind Tozen Phone and [Tozen Home](https://github.com/sakie-me/tozen-home): **a tool that informs you, without grabbing your attention.**

A dumbphone takes features away. Tozen keeps them and puts you in control: you keep the phone you have, and it becomes calm, discreet and predictable.

- **Nothing on the way asks for your attention.** You're told what happened, quietly, and you decide what to do with it.
- **The shortest path to what you already know you want.** Start typing a name or a number, the right contact is already there.
- **Caution over zeal.** The filter never makes a call vanish: every screened call is listed, and calling back takes one tap.
- **What you do a hundred times a day is instant.** No animation between tabs, contacts or the keypad.
- **You change things where you see them.** Edit a contact on its card, not in a hidden menu.
- **Honest by design.** What hasn't been tested is written down, and the code is open to read.

## Why Tozen Phone

- **Unknown callers, filtered.** Straight to voicemail, without ringing, and every filtered call stays visible in Recents.
- **Telemarketing, declined.** French telemarketing ranges and numbers that failed the carrier check go to voicemail. Your contacts never do. Off until you turn it on.
- **Decline with a message.** "Can't talk right now, I'll call you back", sent in one tap.
- **Contacts, managed here.** Numbers, messaging apps, socials (Discord, VRChat, Bluesky, Instagram and more), address with a map link, birthday. All editable in place.
- **Four themes.** Ink, Night, Amber and Paper, shared with Tozen Home if you want.
- **Nothing leaves your phone.** There is no `INTERNET` permission in the app. You can check.

## What's inside

- Contacts with an A to Z wheel and favorites
- Keypad that suggests contacts as you type, whatever the number format
- Recents grouped by person, missed calls in color, block or remove a number
- Full call screen: speaker, mute, keypad, hold, second call, conference
- Screen off when the phone is at your ear
- Long text (emails, addresses) scrolls slowly instead of being cut off
- Screen reader labels and support for the system font size
- English, French, German, Spanish, Dutch, Italian and Japanese

![Tozen Phone: contacts, recents, keypad and incoming call](screenshots.png)

## Install

1. Download `tozen-phone-0.2.0.apk` from [Releases](../../releases).
2. Install it, open Tozen Phone and accept it as your **default phone app**.
3. Contacts and notifications are asked for when needed.

Signing certificate SHA-256:
`6ea1e915c5d7b01ecab4389642f23a02b63305b9f9546324a58d2cc7fd7e45f9`

Requires Android 14 or later.

**Coming from Saku Phone?** Tozen Phone installs as a new app. Your contacts and call history belong to Android, so they're all there. Your options (filter, theme, name order) start over: set them again, make Tozen Phone your default phone app, then uninstall Saku.

Pairs with [Tozen Home](https://github.com/sakie-me/tozen-home): your contacts show up in its search and open here.

## Good to know

Tozen Phone is in beta, and some features can't be tried on a single test phone. **The unknown caller filter is off until you turn it on.** If you can't afford to miss a call, read [TESTING.md](TESTING.md) first: it lists what has been checked in real conditions and what hasn't yet.

Every permission and why it's there: [PERMISSIONS.md](PERMISSIONS.md). Why things work the way they do: [WHY.md](WHY.md). What's new: [CHANGELOG.md](CHANGELOG.md).

Found a bug, or a translation that sounds off? Open an [issue](../../issues).

## License

The code is free software: [GPL 3](LICENSE), with three extra terms written in [NOTICE](NOTICE). In short: keep the credits, and if you change the app or build on its code, give it another name. The names, Japanese characters, logos and the texts about Tozen are mine, see [TRADEMARKS.md](TRADEMARKS.md).

Made by **SAKIΞ** · [sakie.me](https://sakie.me). Code written with Claude (Anthropic) as collaborator.
