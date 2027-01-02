import { RuleTester } from 'oxlint/plugins-dev';
import { pageBackPlugin } from '../../oxlint-config/rules/page-back.js';

new RuleTester({ languageOptions: { parserOptions: { ecmaFeatures: { jsx: true } } } }).run(
  'no-page-back',
  pageBackPlugin.rules['no-page-back'],
  {
    valid: [
      "<PageLayout title=\"Doc\" breadcrumbs={[{ label: 'Design Docs', href: '/admin/design-docs' }]} />",
      '<PageTrail parents={levels} current="Edit" />',
      // Pointing left without going back: a calendar's earlier month, a pager.
      '<Button leftIcon={<ChevronLeft />}>Previous</Button>',
      '<button><ChevronLeftIcon /></button>',
      // Words alone, with nothing pointing left: a filter.
      '<Button onClick={clear}>All roles</Button>',
      // A way on from a page that ended, not a control over one.
      '<Button href="/blog">Back to Blog</Button>',
    ],
    invalid: [
      { code: '<PageLayout backButton={{ onClick }} />', errors: [{ messageId: 'prop' }] },
      {
        code: "import { StepBackButton } from '@flamingo-stack/openframe-frontend-core/components/ui';",
        errors: [{ messageId: 'step' }],
      },
      {
        code: '<Button onClick={goBack} leftIcon={<ArrowLeft className="h-4" />}>Back</Button>',
        errors: [{ messageId: 'handmade' }],
      },
      {
        code: '<Link href="/list"><Chevron02LeftIcon /><span>Back to list</span></Link>',
        errors: [{ messageId: 'handmade' }],
      },
      {
        code: '<Button leftIcon={<Chevron02LeftIcon />} onClick={showList}>All roles</Button>',
        errors: [{ messageId: 'handmade' }],
      },
      { code: "<button><ArrowLeftIcon /> {'Go back'}</button>", errors: [{ messageId: 'handmade' }] },
    ],
  },
);
