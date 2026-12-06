import React from 'react';
import StatusBadge from './StatusBadge';

export default function PrescriptionBadge({ required }) {
  return <StatusBadge enabled={required} positive="Avec ordonnance" negative="Sans ordonnance" />;
}
