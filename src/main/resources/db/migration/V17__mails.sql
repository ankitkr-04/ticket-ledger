-- One row for each email. It is saved in the same transaction as the change it tells about, so neither a slow mail
-- server nor an application that stops can lose it.
--
-- That transaction can be about money, and a refused row would undo it. So nothing here depends on the content: texts
-- have no longest length, and there is no list of allowed kinds that somebody could forget to extend.
CREATE TABLE mails (
    id UUID PRIMARY KEY DEFAULT uuidv7(),
    kind TEXT NOT NULL,
    recipient TEXT NOT NULL,
    subject TEXT NOT NULL,
    body TEXT,
    status VARCHAR(20) NOT NULL DEFAULT 'WAITING',
    attempts INT NOT NULL DEFAULT 0,
    first_attempt_at TIMESTAMPTZ,
    next_attempt_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    sent_at TIMESTAMPTZ,
    last_error TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    CONSTRAINT chk_mail_status CHECK (status IN ('WAITING', 'SENT', 'SKIPPED', 'GAVE_UP'))
);

CREATE INDEX idx_mails_due ON mails (next_attempt_at) WHERE status = 'WAITING';

COMMENT ON COLUMN mails.subject IS 'Rendered when the row is written, like the body, so a later version of the program cannot change it';
COMMENT ON COLUMN mails.body IS 'NULL: the text holds a secret and may not be stored. It is made when the mail is sent.';
COMMENT ON COLUMN mails.status IS
    'WAITING: not sent yet, SENT: the mail server has it, SKIPPED: never sent on purpose, GAVE_UP: refused for good or tried for too long';
COMMENT ON COLUMN mails.first_attempt_at IS 'Trying ends some time after this. A mail that waited because no server was running has not used up its time.';
COMMENT ON COLUMN mails.next_attempt_at IS 'When it may be tried. Moved ahead while somebody does.';
COMMENT ON COLUMN mails.last_error IS 'Never the answer of the mail server in full, because it can name the recipient';
COMMENT ON COLUMN mails.updated_at IS 'For a finished mail the time when it was finished. Some time later the row is deleted.';
