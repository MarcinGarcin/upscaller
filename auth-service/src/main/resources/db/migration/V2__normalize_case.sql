-- usernames and e-mails are stored lower-case so that uniqueness is case-insensitive
UPDATE users SET username = LOWER(username), email = LOWER(email);
