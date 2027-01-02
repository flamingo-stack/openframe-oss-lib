/**
 * A plugin's own rule list with every `warn` an `error`, options kept.
 *
 * lint-spec §2.1: a human sees a yellow squiggle and thinks; an agent sees `exit 0` and moves on. Done as a transform, so
 * a new version of the plugin cannot bring a `warn` in.
 */
export function asErrors(rules) {
  return Object.fromEntries(
    Object.entries(rules).map(([name, value]) => {
      const [severity, ...options] = [value].flat();
      if (severity === 'off' || severity === 0) return [name, 'off'];
      return [name, options.length ? ['error', ...options] : 'error'];
    }),
  );
}
