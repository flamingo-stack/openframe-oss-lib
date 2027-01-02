/** The apps a link can open, and the scheme each registers on a computer. */
export const APP_SCHEMES = {
  console: 'openframe-console',
  fae: 'openframe-chat',
} as const;

/** Which app a link is for. Its author says so; it is never detected. */
export type AppLinkApp = keyof typeof APP_SCHEMES;

export const isAppLinkApp = (name: string): name is AppLinkApp => Object.keys(APP_SCHEMES).includes(name);
