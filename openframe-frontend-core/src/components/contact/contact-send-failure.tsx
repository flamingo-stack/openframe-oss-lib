/** Why the message was not sent. Its room is always kept (two lines on a phone), so the button never moves. */
export function ContactSendFailure({ failure }: { failure: string | null }) {
  return (
    <p role="alert" className="min-h-[2lh] text-ods-error text-h6 content-md:min-h-[1lh]">
      {failure}
    </p>
  );
}
