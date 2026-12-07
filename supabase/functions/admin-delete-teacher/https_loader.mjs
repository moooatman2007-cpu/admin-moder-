export async function resolve(specifier, context, nextResolve) {
  if (specifier.startsWith("https://")) {
    return {
      format: "module",
      shortCircuit: true,
      url: specifier,
    };
  }
  return nextResolve(specifier, context);
}

export async function load(url, context, nextLoad) {
  if (url.startsWith("https://")) {
    if (url.includes("server.ts") || url.includes("http/server")) {
      return {
        format: "module",
        shortCircuit: true,
        source: "export const serve = (fn) => {};",
      };
    }
    if (url.includes("@supabase/supabase-js")) {
      return {
        format: "module",
        shortCircuit: true,
        source: "export const createClient = () => ({});",
      };
    }
    return {
      format: "module",
      shortCircuit: true,
      source: "export default {};",
    };
  }
  return nextLoad(url, context);
}
