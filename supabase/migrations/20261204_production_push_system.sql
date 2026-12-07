-- MIDAR Production Push Notification System Migration
-- Tables: push_notification_tokens, push_notifications
-- RLS, Triggers, and Constraints fulfilling all specifications.

CREATE TABLE IF NOT EXISTS public.push_notification_tokens (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id uuid NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
    device_token text UNIQUE NOT NULL,
    platform text DEFAULT 'android',
    is_active boolean DEFAULT true,
    last_seen_at timestamptz DEFAULT now(),
    created_at timestamptz DEFAULT now(),
    updated_at timestamptz DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_push_notification_tokens_user_active
    ON public.push_notification_tokens (user_id, is_active)
    WHERE is_active = true;

ALTER TABLE public.push_notification_tokens ENABLE ROW LEVEL SECURITY;

DROP POLICY IF EXISTS "Users manage own push tokens" ON public.push_notification_tokens;
CREATE POLICY "Users manage own push tokens"
    ON public.push_notification_tokens
    FOR ALL
    USING (auth.uid() = user_id)
    WITH CHECK (auth.uid() = user_id);

DROP POLICY IF EXISTS "Service role full access on push_notification_tokens" ON public.push_notification_tokens;
CREATE POLICY "Service role full access on push_notification_tokens"
    ON public.push_notification_tokens
    FOR ALL
    TO service_role
    USING (true)
    WITH CHECK (true);

CREATE TABLE IF NOT EXISTS public.push_notifications (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    recipient_user_id uuid NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
    event_type text NOT NULL,
    title text NOT NULL,
    body text NOT NULL,
    data jsonb DEFAULT '{}'::jsonb,
    dedupe_key text UNIQUE NOT NULL,
    status text DEFAULT 'pending',
    provider_message_id text,
    error_message text,
    created_at timestamptz DEFAULT now(),
    sent_at timestamptz
);

CREATE INDEX IF NOT EXISTS idx_push_notifications_recipient_status
    ON public.push_notifications (recipient_user_id, status);

ALTER TABLE public.push_notifications ENABLE ROW LEVEL SECURITY;

DROP POLICY IF EXISTS "Users view own push notifications" ON public.push_notifications;
CREATE POLICY "Users view own push notifications"
    ON public.push_notifications
    FOR SELECT
    USING (auth.uid() = recipient_user_id);

DROP POLICY IF EXISTS "Service role full access on push_notifications" ON public.push_notifications;
CREATE POLICY "Service role full access on push_notifications"
    ON public.push_notifications
    FOR ALL
    TO service_role
    USING (true)
    WITH CHECK (true);

-- RPC for client token registration / update
CREATE OR REPLACE FUNCTION public.upsert_push_notification_token(
    p_device_token text,
    p_platform text DEFAULT 'android'
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_uid uuid := auth.uid();
    v_token text := btrim(coalesce(p_device_token, ''));
BEGIN
    IF v_uid IS NULL THEN
        RAISE EXCEPTION 'Unauthorized' USING ERRCODE = '42501';
    END IF;

    IF v_token = '' THEN
        RAISE EXCEPTION 'Invalid device token' USING ERRCODE = '22023';
    END IF;

    INSERT INTO public.push_notification_tokens (
        user_id,
        device_token,
        platform,
        is_active,
        last_seen_at,
        updated_at
    )
    VALUES (
        v_uid,
        v_token,
        coalesce(nullif(btrim(p_platform), ''), 'android'),
        true,
        now(),
        now()
    )
    ON CONFLICT (device_token) DO UPDATE SET
        user_id = EXCLUDED.user_id,
        is_active = true,
        last_seen_at = now(),
        updated_at = now();

    RETURN jsonb_build_object('success', true);
END;
$$;

REVOKE ALL ON FUNCTION public.upsert_push_notification_token(text, text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.upsert_push_notification_token(text, text) TO authenticated;

-- RPC for client token deactivation on logout
CREATE OR REPLACE FUNCTION public.deactivate_push_notification_token(
    p_device_token text
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_uid uuid := auth.uid();
    v_token text := btrim(coalesce(p_device_token, ''));
BEGIN
    IF v_uid IS NULL THEN
        RAISE EXCEPTION 'Unauthorized' USING ERRCODE = '42501';
    END IF;

    UPDATE public.push_notification_tokens
    SET is_active = false,
        updated_at = now()
    WHERE device_token = v_token
      AND user_id = v_uid;

    RETURN jsonb_build_object('success', true);
END;
$$;

REVOKE ALL ON FUNCTION public.deactivate_push_notification_token(text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.deactivate_push_notification_token(text) TO authenticated;
