-- MIDAR Admin Android: Push Notification Token Registry & Delivery Audit
-- Apply this migration on Supabase (TeacherHub / oknpfsvmopdsgsfbbdcs) when configuring FCM push.

CREATE TABLE IF NOT EXISTS public.admin_device_tokens (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    admin_user_id uuid NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
    fcm_token text NOT NULL UNIQUE,
    platform text NOT NULL DEFAULT 'android',
    device_label text,
    is_active boolean NOT NULL DEFAULT true,
    last_seen_at timestamptz NOT NULL DEFAULT now(),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_admin_device_tokens_active
    ON public.admin_device_tokens (admin_user_id, is_active)
    WHERE is_active = true;

ALTER TABLE public.admin_device_tokens ENABLE ROW LEVEL SECURITY;

DROP POLICY IF EXISTS "Admins manage own device tokens" ON public.admin_device_tokens;
CREATE POLICY "Admins manage own device tokens"
    ON public.admin_device_tokens
    FOR ALL
    USING (auth.uid() = admin_user_id AND public.is_admin())
    WITH CHECK (auth.uid() = admin_user_id AND public.is_admin());

DROP POLICY IF EXISTS "Service role full access on admin_device_tokens" ON public.admin_device_tokens;
CREATE POLICY "Service role full access on admin_device_tokens"
    ON public.admin_device_tokens
    FOR ALL
    TO service_role
    USING (true)
    WITH CHECK (true);

CREATE TABLE IF NOT EXISTS public.admin_notification_deliveries (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    event_key text NOT NULL UNIQUE,
    event_type text NOT NULL,
    entity_id text,
    delivered_tokens_count integer NOT NULL DEFAULT 0,
    created_at timestamptz NOT NULL DEFAULT now()
);

ALTER TABLE public.admin_notification_deliveries ENABLE ROW LEVEL SECURITY;

DROP POLICY IF EXISTS "Service role only on admin_notification_deliveries" ON public.admin_notification_deliveries;
CREATE POLICY "Service role only on admin_notification_deliveries"
    ON public.admin_notification_deliveries
    FOR ALL
    TO service_role
    USING (true)
    WITH CHECK (true);

CREATE OR REPLACE FUNCTION public.upsert_admin_fcm_token(
    p_fcm_token text,
    p_device_label text DEFAULT NULL
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_uid uuid := auth.uid();
    v_token text := btrim(coalesce(p_fcm_token, ''));
BEGIN
    IF v_uid IS NULL OR NOT public.is_admin() THEN
        RAISE EXCEPTION 'Unauthorized: active admin session required' USING ERRCODE = '42501';
    END IF;

    IF v_token = '' THEN
        RAISE EXCEPTION 'Invalid FCM token' USING ERRCODE = '22023';
    END IF;

    INSERT INTO public.admin_device_tokens (
        admin_user_id,
        fcm_token,
        platform,
        device_label,
        is_active,
        last_seen_at,
        updated_at
    )
    VALUES (
        v_uid,
        v_token,
        'android',
        NULLIF(btrim(coalesce(p_device_label, '')), ''),
        true,
        now(),
        now()
    )
    ON CONFLICT (fcm_token) DO UPDATE SET
        admin_user_id = EXCLUDED.admin_user_id,
        device_label = COALESCE(EXCLUDED.device_label, public.admin_device_tokens.device_label),
        is_active = true,
        last_seen_at = now(),
        updated_at = now();

    RETURN jsonb_build_object('success', true);
END;
$$;

REVOKE ALL ON FUNCTION public.upsert_admin_fcm_token(text, text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.upsert_admin_fcm_token(text, text) TO authenticated;

CREATE OR REPLACE FUNCTION public.deactivate_admin_fcm_token(
    p_fcm_token text
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_uid uuid := auth.uid();
    v_token text := btrim(coalesce(p_fcm_token, ''));
BEGIN
    IF v_uid IS NULL THEN
        RAISE EXCEPTION 'Unauthorized' USING ERRCODE = '42501';
    END IF;

    UPDATE public.admin_device_tokens
    SET is_active = false,
        updated_at = now()
    WHERE fcm_token = v_token
      AND admin_user_id = v_uid;

    RETURN jsonb_build_object('success', true);
END;
$$;

REVOKE ALL ON FUNCTION public.deactivate_admin_fcm_token(text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.deactivate_admin_fcm_token(text) TO authenticated;

-- Next step in Supabase Dashboard -> Database -> Webhooks:
-- 1) Create Webhook on table "teacher_subscription_requests" (INSERT) -> Edge Function "send-admin-push"
--    with header x-webhook-secret: <ADMIN_PUSH_WEBHOOK_SECRET>
-- 2) Create Webhook on table "teachers" (INSERT, UPDATE) -> Edge Function "send-admin-push"
--    with header x-webhook-secret: <ADMIN_PUSH_WEBHOOK_SECRET>
