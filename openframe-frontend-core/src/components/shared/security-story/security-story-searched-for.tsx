/**
 * What a search of the stories was read as, when no story holds the words typed (a misspelled name): the end of a
 * sentence, after how many stories or "Showing stories". Every list of stories that is searched says it alike.
 */
export function SecurityStorySearchedFor({ searchedFor, search }: { searchedFor: string; search: string }) {
  return (
    <>
      for <span className="text-ods-text-primary">{searchedFor}</span>. Nothing matches “{search}”.
    </>
  );
}
