-- =============================================================================
-- Read-only verification of Neon roles, memberships, schema, pgcrypto, and ACLs
-- =============================================================================

SELECT
    rolname,
    rolcanlogin,
    rolsuper,
    rolbypassrls,
    rolcreatedb,
    rolcreaterole,
    rolinherit
FROM pg_roles
WHERE rolname IN (
    'assessment_migrator',
    'assessment_app',
    'assessment_faculty',
    'assessment_student',
    'assessment_worker',
    'assessment_proc_owner'
)
ORDER BY rolname;

SELECT
    r.rolname AS role_name,
    m.rolname AS member_name,
    am.admin_option,
    am.set_option,
    am.inherit_option
FROM pg_auth_members am
JOIN pg_roles r ON r.oid = am.roleid
JOIN pg_roles m ON m.oid = am.member
WHERE m.rolname = 'neondb_owner'
  AND r.rolname IN ('assessment_migrator', 'assessment_proc_owner')
ORDER BY r.rolname;

SELECT
    n.nspname AS schema_name,
    pg_get_userbyid(n.nspowner) AS owner_name
FROM pg_namespace n
WHERE n.nspname IN ('public', 'security_internal')
ORDER BY n.nspname;

SELECT
    NOT EXISTS (
        SELECT 1
        FROM pg_namespace n,
             LATERAL aclexplode(COALESCE(n.nspacl, acldefault('n', n.nspowner))) a
        WHERE n.nspname = 'public'
          AND a.grantee = 0
          AND a.privilege_type = 'CREATE'
    ) AS public_create_revoked_from_public,
    has_schema_privilege('assessment_migrator', 'public', 'CREATE') AS migrator_public_create;

SELECT
    e.extname,
    n.nspname AS installed_schema,
    e.extrelocatable,
    has_function_privilege(
        'assessment_proc_owner',
        'security_internal.hmac(bytea,bytea,text)'::regprocedure,
        'EXECUTE'
    ) AS proc_owner_hmac_exec
FROM pg_extension e
JOIN pg_namespace n ON n.oid = e.extnamespace
WHERE e.extname = 'pgcrypto';
