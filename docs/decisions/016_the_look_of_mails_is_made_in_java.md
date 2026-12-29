# Decision 016: The look of mails is made in Java, without a template engine

Decided on 2026-12-29. **Status: accepted, not built.** It comes together with the frontend, so that both share colours, font and logo. Until then mails are plain text, which is valid and arrives as well.

## The question

Mails shall look as good as the website, with a logo and colours. Spring projects mostly use Thymeleaf for that. Is it the right tool for our mails?

## The decision

1. **A mail is a subject and a list of typed blocks:** paragraph, code, facts, note.
2. **Two writers in Java** turn the same blocks into plain text and into HTML. Every mail has both parts.
3. **One frame for all mails**, written by hand: one column, a table of at most 600 pixels, styles inside the elements, system fonts.
4. The mail must make sense without pictures. A logo is a PNG at an https address, with a text beside it.
5. Colours, font and logo stand in one place, taken from the frontend.

## Why

- **Our mails are a few sentences with up to three values.** There is almost no HTML that differs between them.
- **Text and HTML cannot drift apart**, because both come from the same blocks.
- **A missing value does not compile.** A template finds it at runtime, or leaves a hole in the mail without a word. A mail is saved together with a payment, so an error there is expensive.
- **An engine does not solve the hard part**, which is how mail programs show a mail. Classic Outlook needs tables, and Gmail removes a style block that it does not understand.

## What it costs

- Escaping values is our own duty. It belongs in one method, and blocks accept no HTML.
- The frame is HTML in Java, and Spring's documentation advises against that. A new kind of layout needs a developer.
- Each change of the frame has to be looked at in Gmail, Outlook and Apple Mail, light and dark.

## Considered and not chosen

- **Thymeleaf:** managed by Spring Boot and known to everybody, but mistakes show only at runtime, a missing value becomes an empty place, and each mail needs a second template for its text.
- **JTE:** checks templates while compiling, and is the second choice. It is not managed by Spring Boot, its generated code does not fit our null checks without extra work, and one build has either HTML or plain text templates.
- **FreeMarker, Mustache:** stop at a missing value, but only at runtime.
- **MJML or React Email:** good at the layout, but they need Node in the build and an engine for the values.
- **Templates at the mail service:** the finished text would not be saved with the change, and another service would mean building all mails again.

## What would change it

Many different layouts, somebody who designs mails without writing Java, or advertising mails: then JTE. Web pages made by this backend: then Thymeleaf.

## How it will be kept

The texts already stand in few classes (`AccountMails`, `NotificationService`, `SecretTexts`), and sending knows nothing about the look. A test writes every kind of mail with empty, very long and hostile values, and compares text and HTML with a saved file.
