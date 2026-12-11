import type { PluginCreator } from 'postcss';

/** Under `next-styles build`, the root stylesheet's base reaches each page once, through `RouteStyles`. */
declare const nextStylesBase: PluginCreator<Record<string, never>> & {
  PLUGIN_NAME: string;
  buildInput: (env?: NodeJS.ProcessEnv) => string | null;
  isBuildInput: (file: string | undefined, input: string | null, root?: string) => boolean;
};
export = nextStylesBase;
