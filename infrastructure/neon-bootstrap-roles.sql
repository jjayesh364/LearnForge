-- =============================================================================
-- LearnForge Neon Role, Schema & pgcrypto Bootstrap (Zero Passwords)
-- Executed atomically as neondb_owner: psql -1 -v ON_ERROR_STOP=1
-- =============================================================================

-- 1. Create missing roles (least-privilege, no superuser, no bypassrls)
DO $$
DECLARE
    v_login_roles TEXT[] := ARRAY[
        'assessment_migrator',
        'assessment_app',
        'assessment_faculty',
        'assessment_student',
        'assessment_worker'
    ];
    v_role TEXT;
    v_rec  RECORD;
BEGIN
    FOREACH v_role IN ARRAY v_login_roles LOOP
        IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = v_role) THEN
            EXECUTE format(
                'CREATE ROLE %I WITH LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT NOBYPASSRLS NOREPLICATION',
                v_role
            );
        END IF;

        SELECT rolcanlogin, rolsuper, rolbypassrls, rolcreatedb, rolcreaterole, rolinherit
        INTO v_rec
        FROM pg_roles
        WHERE rolname = v_role;

        IF NOT v_rec.rolcanlogin OR v_rec.rolsuper OR v_rec.rolbypassrls
           OR v_rec.rolcreatedb OR v_rec.rolcreaterole OR v_rec.rolinherit THEN
            RAISE EXCEPTION 'Role % has unsafe or invalid attributes: %', v_role, v_rec;
        END IF;
    END LOOP;

    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'assessment_proc_owner') THEN
        CREATE ROLE assessment_proc_owner
            WITH NOLOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT NOBYPASSRLS NOREPLICATION;
    END IF;

    SELECT rolcanlogin, rolsuper, rolbypassrls, rolcreatedb, rolcreaterole, rolinherit
    INTO v_rec
    FROM pg_roles
    WHERE rolname = 'assessment_proc_owner';

    IF v_rec.rolcanlogin OR v_rec.rolsuper OR v_rec.rolbypassrls
       OR v_rec.rolcreatedb OR v_rec.rolcreaterole OR v_rec.rolinherit THEN
        RAISE EXCEPTION 'Role assessment_proc_owner has unsafe or invalid attributes: %', v_rec;
    END IF;
END
$$;

-- 2. Grant neondb_owner explicit SET option for PG 18 ownership & SET ROLE (creator already holds ADMIN)
GRANT assessment_migrator TO neondb_owner WITH SET TRUE;
GRANT assessment_proc_owner TO neondb_owner WITH SET TRUE;

-- 3. Harden public schema & grant DDL privilege strictly to assessment_migrator
REVOKE CREATE ON SCHEMA public FROM PUBLIC;
GRANT USAGE, CREATE ON SCHEMA public TO assessment_migrator;
GRANT USAGE ON SCHEMA public TO assessment_app, assessment_faculty, assessment_student, assessment_worker;

-- 4. Create security_internal schema owned by assessment_migrator (fail-closed if owned by another role)
DO $$
DECLARE
    v_owner TEXT;
BEGIN
    SELECT pg_get_userbyid(n.nspowner)
    INTO v_owner
    FROM pg_namespace n
    WHERE n.nspname = 'security_internal';

    IF v_owner IS NULL THEN
        CREATE SCHEMA security_internal AUTHORIZATION assessment_migrator;
    ELSIF v_owner <> 'assessment_migrator' THEN
        RAISE EXCEPTION 'Schema security_internal already exists with unexpected owner: %', v_owner;
    END IF;
END
$$;

REVOKE ALL ON SCHEMA security_internal FROM PUBLIC;
GRANT USAGE ON SCHEMA security_internal TO assessment_proc_owner;

-- 5. Ensure pgcrypto is installed in security_internal and hmac() is executable by assessment_proc_owner
DO $$
DECLARE
    v_ext_schema TEXT;
BEGIN
    SELECT n.nspname
    INTO v_ext_schema
    FROM pg_extension e
    JOIN pg_namespace n ON n.oid = e.extnamespace
    WHERE e.extname = 'pgcrypto';

    IF v_ext_schema IS NULL THEN
        CREATE EXTENSION pgcrypto WITH SCHEMA security_internal;
    ELSIF v_ext_schema = 'public' THEN
        ALTER EXTENSION pgcrypto SET SCHEMA security_internal;
    ELSIF v_ext_schema <> 'security_internal' THEN
        RAISE EXCEPTION 'Extension pgcrypto is installed in unexpected schema: %', v_ext_schema;
    END IF;

    IF to_regprocedure('security_internal.hmac(bytea,bytea,text)') IS NULL THEN
        RAISE EXCEPTION 'Expected function security_internal.hmac(bytea,bytea,text) not found after pgcrypto setup';
    END IF;
END
$$;

GRANT EXECUTE ON FUNCTION security_internal.hmac(bytea, bytea, text) TO assessment_proc_owner;
