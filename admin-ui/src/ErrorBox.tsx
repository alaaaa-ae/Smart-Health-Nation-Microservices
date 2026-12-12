import type { ApiError } from "./api";

/** The API's message, its stable code, and the invalid fields (validation errors). */
export function ErrorBox({ error }: { error: ApiError }) {
  return (
    <div className="notice notice-error" role="alert">
      <p>
        <strong>{error.message}</strong> <span className="muted mono">({error.code})</span>
      </p>
      {error.details.length > 0 && (
        <ul>
          {error.details.map((d) => (
            <li key={`${d.field}-${d.message}`}>
              <span className="mono">{d.field}</span> : {d.message}
            </li>
          ))}
        </ul>
      )}
    </div>
  );
}
