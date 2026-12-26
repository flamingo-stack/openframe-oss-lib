import { fireEvent, render, screen } from '@testing-library/react';
import { expect, it, vi } from 'vitest';

import { SEOEditorPreview } from '../seo-editor-preview';

it('edits the keywords as a list, one entry at a time', () => {
  const onChange = vi.fn();
  const none = () => {};
  render(
    <SEOEditorPreview
      seoTitle=""
      seoDescription=""
      seoKeywords={['iis', 'web servers, windows']}
      ogImageUrl=""
      title="T"
      summary="S"
      featuredImage=""
      onSeoTitleChange={none}
      onSeoDescriptionChange={none}
      onSeoKeywordsChange={onChange}
      onOgImageUrlChange={none}
    />,
  );
  const field = screen.getByLabelText('SEO Keywords');
  fireEvent.change(field, { target: { value: 'patching' } });
  fireEvent.click(screen.getByRole('button', { name: 'Add' }));
  expect(onChange).toHaveBeenLastCalledWith(['iis', 'web servers, windows', 'patching']);
  // An entry may hold a comma: it is one entry.
  fireEvent.click(screen.getByRole('button', { name: 'Remove web servers, windows tag' }));
  expect(onChange).toHaveBeenLastCalledWith(['iis']);
});
