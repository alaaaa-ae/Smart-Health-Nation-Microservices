import React, { useEffect, useId, useRef } from 'react';
import Button from './Button';
import Icon from './Icon';
import '../styles/drawer.css';

export default function FormDrawer({ title, description, closeHref, children }) {
  const dialog = useRef(null);
  const headingId = useId();
  const descriptionId = useId();

  useEffect(() => {
    const element = dialog.current;
    element.showModal();
    return () => element.close();
  }, []);

  function close(event) {
    event.preventDefault();
    window.location.assign(closeHref);
  }

  return <dialog ref={dialog} className="form-drawer" aria-labelledby={headingId}
    aria-describedby={description ? descriptionId : undefined} onCancel={close}>
    <header className="form-drawer-header">
      <div><h2 id={headingId}>{title}</h2>{description && <p id={descriptionId}>{description}</p>}</div>
      <Button href={closeHref} className="drawer-close" aria-label="Fermer le formulaire" title="Fermer le formulaire">
        <Icon name="close" />
      </Button>
    </header>
    {children}
  </dialog>;
}

