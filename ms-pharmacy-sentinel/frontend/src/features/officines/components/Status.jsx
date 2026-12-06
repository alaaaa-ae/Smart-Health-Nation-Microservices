import React from 'react';

export default function Status({ active }) {
  return <span className={active ? 'status active' : 'status'}>{active ? 'Active' : 'Désactivée'}</span>;
}
