import React from 'react';

export default function DataFeedback({ state }) {
  if (state.loading) return <p className="feedback" role="status">Chargement…</p>;
  if (state.error) return <p className="feedback error" role="alert">{state.error}</p>;
  return null;
}
