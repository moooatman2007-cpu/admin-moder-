-- file: sql/create_audit_logs.sql
-- Purpose: Create table for auditing administrative operations and set RLS policies.
-- This requires admin privileges to execute in Supabase SQL Editor.

CREATE TABLE IF NOT EXISTS public.admin_audit_logs (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    admin_id UUID REFERENCES auth.users(id),
    target_teacher_id UUID REFERENCES public.teachers(id),
    operation_type TEXT NOT NULL,
    operation_details TEXT,
    result_status TEXT,
    created_at TIMESTAMP WITH TIME ZONE DEFAULT timezone('utc'::text, now()) NOT NULL
);

-- RLS Policy: Only admins can insert and read logs
ALTER TABLE public.admin_audit_logs ENABLE ROW LEVEL SECURITY;

-- Allow admins to insert logs
CREATE POLICY "Admins can insert audit logs" ON public.admin_audit_logs
    FOR INSERT TO authenticated
    WITH CHECK (EXISTS (SELECT 1 FROM public.admin_users WHERE user_id = auth.uid() AND is_active = true));

-- Allow admins to view logs
CREATE POLICY "Admins can view audit logs" ON public.admin_audit_logs
    FOR SELECT TO authenticated
    USING (EXISTS (SELECT 1 FROM public.admin_users WHERE user_id = auth.uid() AND is_active = true));
