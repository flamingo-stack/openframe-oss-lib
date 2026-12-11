/**
 * THE comment limits, read by the comment box (`CommentComposer`: a counter near the limit, Send disabled past it,
 * the title field cut at its limit) and by every server that stores a comment, so the two can never disagree.
 * Characters are counted after trimming, as the server stores them.
 */
export const COMMENT_BODY_MAX_CHARS = 5000;
export const COMMENT_TITLE_MAX_CHARS = 200;
/** The share of the body limit at which the box starts showing how many characters are used. */
export const COMMENT_COUNTER_FROM = 0.8;
