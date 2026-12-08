-- Trigger-only helper: this function must never be callable through PostgREST.
REVOKE ALL ON FUNCTION public.attach_buffered_waha_ack_to_attempt() FROM PUBLIC, anon, authenticated;
