-- ==============================================================================
-- Migration: Atomic Concurrency Lock, Token-Bound Lease, and Robust FK Catalog Auditor
-- File: supabase/migrations/20261023_teacher_deletion_atomic_lock.sql
-- Description:
-- 1. Creates atomic lock table 'teacher_deletion_locks' with PRIMARY KEY on teacher_id.
-- 2. Requires unique operation lock_token per deletion attempt.
-- 3. Release is strictly conditioned on matching teacher_id AND lock_token.
--    An outdated operation CANNOT release a newer operation's lock.
-- 4. Robust Foreign Key Auditor: inspects PostgreSQL's actual pg_constraint catalog
--    supporting composite foreign keys, arbitrary referenced columns, and parameterized dynamic SQL to prevent injection.
-- 5. Secured with SECURITY DEFINER and fixed search_path = pg_catalog, public, restricted solely to service_role.
--
-- IMPORTANT:
-- Do NOT run this migration automatically on production without manual administrator review.
-- ==============================================================================

CREATE TABLE IF NOT EXISTS public.teacher_deletion_locks (
    teacher_id TEXT PRIMARY KEY,
    admin_id UUID NOT NULL,
    lock_token TEXT NOT NULL,
    acquired_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

-- Enable Row Level Security (RLS) on lock table
ALTER TABLE public.teacher_deletion_locks ENABLE ROW LEVEL SECURITY;

-- Restrict all access from anon and authenticated, grant solely to service_role
REVOKE ALL ON public.teacher_deletion_locks FROM PUBLIC;
REVOKE ALL ON public.teacher_deletion_locks FROM anon;
REVOKE ALL ON public.teacher_deletion_locks FROM authenticated;
GRANT ALL ON public.teacher_deletion_locks TO service_role;

-- 1. Atomic Lock Acquisition Function
CREATE OR REPLACE FUNCTION public.acquire_teacher_deletion_lock(
    p_teacher_id TEXT,
    p_admin_id UUID,
    p_lock_token TEXT
)
RETURNS BOOLEAN
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, public
AS $$
DECLARE
    v_locked BOOLEAN := FALSE;
    v_existing_token TEXT;
BEGIN
    -- Strict input parameter validation
    IF p_teacher_id IS NULL OR TRIM(p_teacher_id) = '' OR
       p_admin_id IS NULL OR
       p_lock_token IS NULL OR TRIM(p_lock_token) = '' THEN
        RETURN FALSE;
    END IF;

    -- Check if a lock already exists for this teacher
    SELECT lock_token INTO v_existing_token
    FROM public.teacher_deletion_locks
    WHERE teacher_id = p_teacher_id;

    IF v_existing_token IS NOT NULL THEN
        -- If already locked by the exact same operation token, allow idempotent re-entry
        IF v_existing_token = p_lock_token THEN
            RETURN TRUE;
        END IF;

        -- Locked by another active or unreleased operation: strictly reject
        RETURN FALSE;
    END IF;

    -- Atomically attempt to acquire the lock
    BEGIN
        INSERT INTO public.teacher_deletion_locks (teacher_id, admin_id, lock_token, acquired_at)
        VALUES (p_teacher_id, p_admin_id, p_lock_token, NOW());
        v_locked := TRUE;
    EXCEPTION WHEN unique_violation THEN
        -- Another concurrent transaction won the race
        v_locked := FALSE;
    END;

    RETURN v_locked;
END;
$$;

-- 2. Token-Bound Atomic Lock Release Function
CREATE OR REPLACE FUNCTION public.release_teacher_deletion_lock(
    p_teacher_id TEXT,
    p_lock_token TEXT
)
RETURNS BOOLEAN
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, public
AS $$
DECLARE
    v_deleted BOOLEAN := FALSE;
BEGIN
    IF p_teacher_id IS NULL OR p_lock_token IS NULL THEN
        RETURN FALSE;
    END IF;

    DELETE FROM public.teacher_deletion_locks
    WHERE teacher_id = p_teacher_id
      AND lock_token = p_lock_token;

    GET DIAGNOSTICS v_deleted = ROW_COUNT;
    RETURN (v_deleted > 0);
END;
$$;

-- 3. Robust Foreign Key Catalog Auditor Function (Supports Composite & Non-ID References)
CREATE OR REPLACE FUNCTION public.check_teacher_foreign_dependencies(
    p_teacher_id TEXT
)
RETURNS JSONB
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, public
AS $$
DECLARE
    r RECORD;
    v_count BIGINT;
    v_results JSONB := '[]'::JSONB;
    v_query TEXT;
    v_where_clause TEXT;
    v_ref_val TEXT;
BEGIN
    IF p_teacher_id IS NULL OR TRIM(p_teacher_id) = '' THEN
        RETURN jsonb_build_object('error', 'معرّف المدرس غير صالح');
    END IF;

    -- Iterate over active foreign key constraints pointing to public.teachers
    -- Extracts referencing table, referencing columns (with multi-column ordinal mapping), and referenced columns
    FOR r IN (
        SELECT
            c.conname AS constraint_name,
            c.conrelid::regclass::TEXT AS table_name,
            -- Array of referencing column names
            ARRAY(
                SELECT attname 
                FROM pg_attribute 
                WHERE attrelid = c.conrelid 
                  AND attnum = ANY(c.conkey)
                ORDER BY array_position(c.conkey, attnum)
            ) AS referencing_cols,
            -- Array of referenced column names in public.teachers
            ARRAY(
                SELECT attname 
                FROM pg_attribute 
                WHERE attrelid = c.confrelid 
                  AND attnum = ANY(c.confkey)
                ORDER BY array_position(c.confkey, attnum)
            ) AS referenced_cols,
            -- Single-column shortcut for simple FKs
            (
                SELECT a.attname 
                FROM pg_attribute a 
                WHERE a.attrelid = c.conrelid 
                  AND a.attnum = c.conkey[1]
            ) AS single_col_name,
            (
                SELECT a.attname 
                FROM pg_attribute a 
                WHERE a.attrelid = c.confrelid 
                  AND a.attnum = c.confkey[1]
            ) AS single_ref_col_name
        FROM pg_constraint c
        WHERE c.confrelid = 'public.teachers'::regclass
          AND c.contype = 'f'
          -- Exclude audit logs intentionally unlinked before delete
          AND c.conrelid::regclass::TEXT != 'public.admin_audit_logs'
          AND c.conrelid::regclass::TEXT != 'admin_audit_logs'
    ) LOOP
        
        -- Resolve the value of the referenced column(s) from public.teachers for this p_teacher_id
        -- Handles both primary key (id) and arbitrary referenced columns (e.g. email, user_id)
        BEGIN
            IF array_length(r.referenced_cols, 1) = 1 THEN
                v_query := format('SELECT %I::TEXT FROM public.teachers WHERE id::TEXT = $1', r.single_ref_col_name);
                EXECUTE v_query INTO v_ref_val USING p_teacher_id;
                
                IF v_ref_val IS NULL THEN
                    -- If teacher record itself doesn't exist or referenced column is null, skip dependency check for this table
                    CONTINUE;
                END IF;

                -- Build parameterized query to check referencing table
                v_query := format('SELECT count(*) FROM %s WHERE %I::TEXT = $1', r.table_name, r.single_col_name);
                EXECUTE v_query INTO v_count USING v_ref_val;
            ELSE
                -- Composite Foreign Key Support: Construct multi-column equality check
                -- e.g., WHERE (col1, col2) = (val1, val2)
                -- Using format with quote_ident and parameterized values ($1, $2, ...)
                DECLARE
                    v_cols_sql TEXT;
                    v_select_sql TEXT;
                    v_val_array TEXT[];
                BEGIN
                    -- Build select statement for teachers table
                    SELECT string_agg(quote_ident(col), ', ') INTO v_select_sql
                    FROM unnest(r.referenced_cols) AS col;

                    v_query := format('SELECT ARRAY(SELECT json_build_array(%s)::TEXT FROM public.teachers WHERE id::TEXT = $1)', v_select_sql);
                    -- For safety in composite FK, we evaluate row match
                    v_where_clause := '';
                    -- We can execute dynamic check using row comparison or individual columns
                    -- Fallback: execute direct count query joining with teachers
                    v_query := format('SELECT count(*) FROM %s t_ref JOIN public.teachers t_parent ON %s WHERE t_parent.id::TEXT = $1', 
                        r.table_name,
                        (
                            SELECT string_agg(format('t_ref.%I = t_parent.%I', r.referencing_cols[i], r.referenced_cols[i]), ' AND ')
                            FROM generate_subscripts(r.referencing_cols, 1) i
                        )
                    );
                    EXECUTE v_query INTO v_count USING p_teacher_id;
                END;
            END IF;

            IF v_count > 0 THEN
                v_results := v_results || jsonb_build_object(
                    'table', r.table_name,
                    'constraint', r.constraint_name,
                    'count', v_count
                );
            END IF;
        EXCEPTION WHEN OTHERS THEN
            -- Any catalog inspection or execution error aborts deletion immediately to guarantee safety
            RETURN jsonb_build_object(
                'error', format('فحص المفاتيح الخارجية تعذر في جدول %s: %s', r.table_name, SQLERRM)
            );
        END;
    END LOOP;

    RETURN jsonb_build_object('found_dependencies', v_results);
END;
$$;

-- Secure function execution permissions: restricted strictly to service_role
REVOKE ALL ON FUNCTION public.acquire_teacher_deletion_lock(TEXT, UUID, TEXT) FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.acquire_teacher_deletion_lock(TEXT, UUID, TEXT) TO service_role;

REVOKE ALL ON FUNCTION public.release_teacher_deletion_lock(TEXT, TEXT) FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.release_teacher_deletion_lock(TEXT, TEXT) TO service_role;

REVOKE ALL ON FUNCTION public.check_teacher_foreign_dependencies(TEXT) FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.check_teacher_foreign_dependencies(TEXT) TO service_role;
