DO $$
BEGIN
    IF to_regclass('public.app_user_roles') IS NOT NULL
       AND to_regclass('public.user_roles') IS NULL THEN
        ALTER TABLE app_user_roles RENAME TO user_roles;
    ELSIF to_regclass('public.user_roles') IS NULL THEN
        CREATE TABLE user_roles (
            user_id BIGINT NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
            roles VARCHAR(40) NOT NULL,
            PRIMARY KEY (user_id, roles)
        );
    END IF;
END $$;
