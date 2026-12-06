import React from 'react';

export default function StatusBadge({ enabled, positive, negative }) {
  return <span className={`registry-badge${enabled ? ' positive' : ''}`}>
    <span aria-hidden="true" />{enabled ? positive : negative}
  </span>;
}
