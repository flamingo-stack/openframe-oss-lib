import { useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { ArticleAuthorByline, AuthorDetailView, EntityList } from '@flamingo-stack/openframe-frontend-core/components'
import { extractItems } from '@flamingo-stack/openframe-frontend-core/utils'
import type { EntityAuthor, EntityListGroupData, EntityListItem } from '@flamingo-stack/openframe-frontend-core/types'
import { EP } from '../config/endpoints'
import { PageError } from '../components/page-state'

/**
 * Authors demo — the two author surfaces an embedder can host:
 *
 *   1. `<AuthorDetailView>` — the FULL author page body (breadcrumb, name,
 *      role and bio, picture and links) with the list as children — exactly what the hub's
 *      /authors/[slug] renders.
 *   1b. `<ArticleAuthorByline>` — the end-of-article author-description card
 *      (avatar + linked name + job title + BIO). Fully embeddable: Link/Image
 *      render through the embed-shims, the avatar proxies through the ambient
 *      `ChatRuntime.endpoints.imageProxyUrlPrefix` (`/content/api/image-proxy`
 *      here), and `fallbackBio` is plain copy (no hub config import).
 *
 *   2. `<EntityList>`: everything the author published, kind by kind, from
 *      `/content/api/related-content?authorId=…`: each kind's exact count and
 *      first page, then `&types=<kind>&page=<n>` for the next ones.
 *
 * Author DISCOVERY (this page's picker) reuses the hydrated `author` payload
 * the hub attaches to its public list rows (`/content/api/releases` →
 * `hydrateAuthor`): id (profile UUID, feeds `authorId`), full_name,
 * avatar_url, job_title, `about` (the bio) and the publicly-gated author-page
 * `slug` — there is no dedicated public authors-list endpoint today.
 *
 * The byline's name is plain text: this app has no author page, and an author
 * payload carries no address of its own for the content-URL composer to open.
 */

/** Discover authors from the hydrated release list payload (50 newest). */
function useDiscoveredAuthors() {
  return useQuery({
    queryKey: ['authors-from-releases'],
    queryFn: async (): Promise<EntityAuthor[]> => {
      const res = await fetch(`${EP.productReleases}?limit=50`)
      if (!res.ok) throw new Error(`Request failed (${res.status})`)
      const rows = extractItems(await res.json()) as Array<{ author?: EntityAuthor }>
      const byId = new Map<string, EntityAuthor>()
      for (const row of rows) {
        const a = row.author
        if (a?.id && a.full_name && !byId.has(a.id)) byId.set(a.id, a)
      }
      return [...byId.values()]
    },
    // House useQuery posture: no stale cache, refetch on mount/focus —
    // guarantees fresh data + correct loading states.
    staleTime: 0,
    gcTime: 0,
    refetchOnMount: true,
    refetchOnWindowFocus: true,
  })
}

/** What an author published: each kind's exact count and its first page. */
function useAuthorContent(authorId: string | undefined) {
  return useQuery({
    queryKey: ['author-content', authorId],
    enabled: !!authorId,
    queryFn: () => readJson<{ groups: EntityListGroupData[] }>(EP.authorContent(authorId!)),
  })
}

async function readJson<T>(url: string): Promise<T> {
  const res = await fetch(url)
  if (!res.ok) throw new Error(`Request failed (${res.status})`)
  return res.json() as Promise<T>
}

export function AuthorsPage() {
  const { data: authors, error, isLoading } = useDiscoveredAuthors()
  const [selectedId, setSelectedId] = useState<string | null>(null)

  const selected = authors?.find((a) => a.id === selectedId) ?? authors?.[0]
  const content = useAuthorContent(selected?.id)

  if (error) return <PageError title="Couldn't load authors" detail={(error as Error).message} />
  if (isLoading) return <div className="p-10 text-sm text-ods-text-secondary">Loading authors…</div>
  if (!authors || !selected) {
    return (
      <PageError
        title="No authors found"
        detail="The hub's /content/api/releases rows carried no hydrated author payloads."
      />
    )
  }

  return (
    <div className="space-y-8 p-6">
      <div>
        <h1 className="text-2xl font-semibold text-ods-text-primary">Authors</h1>
        <p className="mt-2 max-w-3xl text-sm text-ods-text-secondary">
          The embeddable author byline (description card) + the list of what the author
          published, both fed through <code>/content</code>. Pick an author discovered from the
          hub's release payloads:
        </p>
      </div>

      {/* Author picker */}
      <div className="flex flex-wrap gap-2">
        {authors.map((a) => (
          <button
            key={a.id}
            type="button"
            onClick={() => setSelectedId(a.id ?? null)}
            className={`rounded-md border px-3 py-1.5 text-sm transition-colors ${
              a.id === selected.id
                ? 'border-ods-text-secondary bg-ods-bg text-ods-text-primary'
                : 'border-ods-border bg-ods-card text-ods-text-secondary hover:text-ods-text-primary'
            }`}
          >
            {a.full_name}
          </button>
        ))}
      </div>

      {/* 1. The FULL embedded author page — `<AuthorDetailView>` (breadcrumb,
            name, role and bio, picture and links) with what they published as children:
            the exact composition the hub's /authors/[slug] renders. The
            release payload's author lacks social links (no public
            authors API yet), so its row shows the picture alone. */}
      <AuthorDetailView
        parents={[{ label: 'Home', href: '/' }]}
        author={{
          id: selected.id ?? '',
          slug: selected.slug ?? '',
          fullName: selected.full_name ?? 'Unknown Author',
          avatarUrl: selected.avatar_url,
          about: selected.about ?? null,
          jobTitle: selected.job_title ?? null,
          company: null,
          knowsAbout: [],
          socialLinks: [],
        }}
      >
        {/* Everything this profile published, kind by kind: a next page is one request for that page. */}
        {content.error ? (
          <PageError title="Couldn't load what this author published" detail={content.error.message} />
        ) : (
          <EntityList
            key={selected.id}
            groups={content.data?.groups ?? []}
            loading={content.isLoading}
            loadPage={async (type, page) =>
              (await readJson<{ refs: EntityListItem[] }>(EP.authorContent(selected.id!, { types: type, page: String(page) }))).refs
            }
          />
        )}
      </AuthorDetailView>

      {/* 2. The standalone byline card (end-of-article author description), its name plain text. */}
      <ArticleAuthorByline
        author={selected.full_name}
        avatar={selected.avatar_url}
        jobTitle={selected.job_title}
        bio={selected.about}
        fallbackBio="Contributing author."
      />
    </div>
  )
}
