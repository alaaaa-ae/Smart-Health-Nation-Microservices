import React from 'react';

export default function Button({ href, variant = 'secondary', children, className = '', ...props }) {
  const classes = `registry-button ${variant} ${className}`.trim();
  if (href) return <a className={classes} href={href} {...props}>{children}</a>;
  return <button type="button" className={classes} {...props}>{children}</button>;
}
