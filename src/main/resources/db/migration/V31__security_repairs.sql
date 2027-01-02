-- ---------- Rights that ended ----------

ALTER TABLE users ADD COLUMN rights_ended_at TIMESTAMPTZ;

COMMENT ON COLUMN users.rights_ended_at IS
    'When the owner last took a theatre, or all admin rights, from this person. Invitations that are not newer do not work for them any more. NULL: never';
