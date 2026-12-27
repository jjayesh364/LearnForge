-- =============================================================================
-- LearnForge — Neon Stage 2C: V1 Runtime Least-Privilege Grants
-- =============================================================================
-- Required execution role : assessment_migrator (or neondb_owner with SET ROLE)
-- Transaction boundary    : Single atomic transaction (psql -1 -v ON_ERROR_STOP=1)
-- Safety                  : Fail-closed preconditions; no RLS weakening;
--                           no flyway_schema_history grant to assessment_app.
-- =============================================================================

\set ON_ERROR_STOP on

DO $$
DECLARE
    v_role TEXT;
    v_tbl  TEXT;
    v_rec  RECORD;
BEGIN
    IF CURRENT_USER <> 'assessment_migrator' THEN
        RAISE EXCEPTION 'neon-grant-v1-runtime.sql must be executed as assessment_migrator (current: %)', CURRENT_USER;
    END IF;

    FOREACH v_role IN ARRAY ARRAY['assessment_app', 'assessment_worker'] LOOP
        SELECT rolsuper, rolbypassrls
        INTO v_rec
        FROM pg_roles
        WHERE rolname = v_role;

        IF NOT FOUND THEN
            RAISE EXCEPTION 'Precondition failed: role % does not exist', v_role;
        END IF;

        IF v_rec.rolsuper OR v_rec.rolbypassrls THEN
            RAISE EXCEPTION 'Precondition failed: role % has unsafe attributes (super=%, bypassrls=%)',
                v_role, v_rec.rolsuper, v_rec.rolbypassrls;
        END IF;
    END LOOP;

    FOREACH v_tbl IN ARRAY ARRAY[
        'users',
        'auth_tokens',
        'account_locks',
        'audit_logs',
        'spring_session',
        'spring_session_attributes'
    ] LOOP
        SELECT pg_get_userbyid(c.relowner) AS owner_name,
               c.relrowsecurity,
               c.relforcerowsecurity
        INTO v_rec
        FROM pg_class c
        JOIN pg_namespace n ON n.oid = c.relnamespace
        WHERE n.nspname = 'public'
          AND c.relname = v_tbl
          AND c.relkind = 'r';

        IF NOT FOUND THEN
            RAISE EXCEPTION 'Precondition failed: public.% does not exist', v_tbl;
        END IF;

        IF v_rec.owner_name <> 'assessment_migrator' THEN
            RAISE EXCEPTION 'Precondition failed: public.% must be owned by assessment_migrator (found: %)',
                v_tbl, v_rec.owner_name;
        END IF;

        IF NOT v_rec.relrowsecurity OR NOT v_rec.relforcerowsecurity THEN
            RAISE EXCEPTION 'Precondition failed: public.% must have ENABLE and FORCE ROW LEVEL SECURITY', v_tbl;
        END IF;
    END LOOP;
END
$$;

-- Least-privilege runtime grants for V1 tables (matching V3 RLS policies)
GRANT SELECT, INSERT, UPDATE ON public.users, public.auth_tokens, public.account_locks TO assessment_app;
GRANT SELECT, INSERT ON public.audit_logs TO assessment_app;
GRANT SELECT, INSERT, UPDATE, DELETE ON public.spring_session, public.spring_session_attributes TO assessment_app;

-- Execution worker audit trail insert (matching V3 p_audit_logs_worker_ins policy)
GRANT INSERT ON public.audit_logs TO assessment_worker;

-- Post-grant verification (positive and negative privilege assertions)
DO $$
BEGIN
    IF NOT has_table_privilege('assessment_app', 'public.users', 'SELECT, INSERT, UPDATE')
       OR has_table_privilege('assessment_app', 'public.users', 'DELETE')
       OR NOT has_table_privilege('assessment_app', 'public.auth_tokens', 'SELECT, INSERT, UPDATE')
       OR has_table_privilege('assessment_app', 'public.auth_tokens', 'DELETE')
       OR NOT has_table_privilege('assessment_app', 'public.account_locks', 'SELECT, INSERT, UPDATE')
       OR has_table_privilege('assessment_app', 'public.account_locks', 'DELETE')
       OR NOT has_table_privilege('assessment_app', 'public.audit_logs', 'SELECT, INSERT')
       OR has_table_privilege('assessment_app', 'public.audit_logs', 'UPDATE')
       OR has_table_privilege('assessment_app', 'public.audit_logs', 'DELETE')
       OR NOT has_table_privilege('assessment_app', 'public.spring_session', 'SELECT, INSERT, UPDATE, DELETE')
       OR NOT has_table_privilege('assessment_app', 'public.spring_session_attributes', 'SELECT, INSERT, UPDATE, DELETE') THEN
        RAISE EXCEPTION 'V1 grant verification failed for assessment_app';
    END IF;

    IF has_table_privilege('assessment_app', 'public.flyway_schema_history', 'SELECT') THEN
        RAISE EXCEPTION 'Least-privilege violation: assessment_app must not hold SELECT on public.flyway_schema_history';
    END IF;

    IF NOT has_table_privilege('assessment_worker', 'public.audit_logs', 'INSERT')
       OR has_table_privilege('assessment_worker', 'public.audit_logs', 'SELECT')
       OR has_table_privilege('assessment_worker', 'public.audit_logs', 'UPDATE')
       OR has_table_privilege('assessment_worker', 'public.audit_logs', 'DELETE') THEN
        RAISE EXCEPTION 'V1 grant verification failed for assessment_worker on public.audit_logs';
    END IF;
END
$$;
