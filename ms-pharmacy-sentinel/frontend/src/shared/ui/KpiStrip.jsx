import React from 'react';

const number = new Intl.NumberFormat('fr-MA');
export default function KpiStrip({ items }) {
  if (!items.length) return null;
  return <dl className="registry-kpis" style={{ '--kpi-count': items.length }}>
    {items.map(([label, value]) => <div key={label}><dt>{label}</dt><dd>{number.format(value)}</dd></div>)}
  </dl>;
}
