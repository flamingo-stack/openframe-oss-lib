module.exports = {
  icon: true,
  typescript: true,
  ref: false,
  memo: false,
  titleProp: false,
  descProp: false,
  exportType: 'named',
  jsxRuntime: 'automatic',
  // The generated files' own format. SVGR's Prettier also reads the repository's .editorconfig (indent_size = 4), so
  // without this a rebuild re-indented every icon; the committed set is 2 spaces.
  prettierConfig: { tabWidth: 2, useTabs: false },
  replaceAttrValues: {
    '#888': '{color}',
    '#888888': '{color}',
    // The other colours of a mark drawn in more than one (see icons-v2/icon-colors.json).
    '#fe0001': '{secondaryColor}',
    '#fe0002': '{tertiaryColor}',
  },
  svgProps: {
    width: '{size}',
    height: '{size}',
    className: '{className}',
  },
  template: (variables, { tpl }) => {
    const componentName = variables.componentName;
    const propsInterface = `${componentName}Props`;

    return tpl`
import type { SVGProps } from 'react';

export interface ${propsInterface} extends Omit<SVGProps<SVGSVGElement>, 'width' | 'height'> {
  className?: string;
  size?: number;
  color?: string;
}

export function ${componentName}({
  className = '',
  size = 24,
  color = 'currentColor',
  ...props
}: ${propsInterface}) {
  return ${variables.jsx};
}
`;
  },
};
