export function ConsentBadge({ consent }: { consent?: string | null }) {
  if (!consent) return null;
  if (consent === 'YES') return <span className="badge green">consented</span>;
  return <span className="badge red">{consent === 'NO' ? 'did not consent' : 'no consent recorded'}</span>;
}
