-- Adversarial M11: refresh-token rotation families. Every rotation chain
-- shares a family_id so replaying an already-rotated (revoked) token can
-- revoke the whole family, including the live successor.
ALTER TABLE refresh_tokens ADD COLUMN family_id UUID;

UPDATE refresh_tokens SET family_id = id WHERE family_id IS NULL;

ALTER TABLE refresh_tokens ALTER COLUMN family_id SET NOT NULL;

CREATE INDEX refresh_tokens_family_id_idx ON refresh_tokens (family_id);
