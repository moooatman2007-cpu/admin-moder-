-- Trigger-only function: callers must not invoke it directly through PostgREST.
REVOKE ALL ON FUNCTION public.guard_admin_users_mutation() FROM PUBLIC, anon, authenticated;
