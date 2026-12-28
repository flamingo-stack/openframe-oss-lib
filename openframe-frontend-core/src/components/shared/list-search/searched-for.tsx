/**
 * What a list's search was read as, when nothing holds the words typed (a misspelled name): the end of a sentence, after
 * how many records it found or "Showing …". Every list that corrects a search says it alike.
 */
export function SearchedFor({ searchedFor, search }: { searchedFor: string; search: string }) {
  return (
    <>
      for <span className="text-ods-text-primary">{searchedFor}</span>. Nothing matches “{search}”.
    </>
  );
}
