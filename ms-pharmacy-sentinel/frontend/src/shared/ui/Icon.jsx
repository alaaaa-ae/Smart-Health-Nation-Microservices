import React from 'react';

export default function Icon({ name }) {
  const paths = {
    eye: "M2 12s3.6-6 10-6 10 6 10 6-3.6 6-10 6S2 12 2 12Zm13 0a3 3 0 1 1-6 0 3 3 0 0 1 6 0Z",
    edit: "M12 20H4v-4L16 4l4 4-12 12m6-14 4 4",
    power: "M12 3v9M6.7 5.7a8 8 0 1 0 10.6 0",
    restore: "M3 5v5h5M3.5 10a8 8 0 1 1 2 7",
    close: "m6 6 12 12M18 6 6 18",
    menu: 'M4 6h16M4 12h16M4 18h16',
    moon: 'M20 15.5A8.5 8.5 0 0 1 8.5 4 8.5 8.5 0 1 0 20 15.5Z',
    sun: 'M12 2v2m0 16v2M2 12h2m16 0h2M5 5l1.5 1.5m11 11L19 19M19 5l-1.5 1.5m-11 11L5 19M17 12a5 5 0 1 1-10 0 5 5 0 0 1 10 0Z',
    bell: 'M18 8a6 6 0 0 0-12 0c0 7-3 7-3 9h18c0-2-3-2-3-9m-8 12a2 2 0 0 0 4 0',
    chevron: 'm6 9 6 6 6-6',
    next: 'm9 6 6 6-6 6',
    previous: 'm15 6-6 6 6 6',
    grid: 'M3 3h7v7H3Zm11 0h7v7h-7ZM3 14h7v7H3Zm11 0h7v7h-7Z',
    pill: 'M8 4a5 5 0 0 1 7 0l5 5a5 5 0 0 1 0 7l-4 4a5 5 0 0 1-7 0l-5-5a5 5 0 0 1 0-7Zm0 0 12 12',
    filter: 'M4 6h16M7 12h10m-7 6h4',
    download: 'M12 3v12m-4-4 4 4 4-4M4 16v4h16v-4',
    upload: 'M12 16V4m-4 4 4-4 4 4M4 16v4h16v-4',
    users: 'M16 21v-2a4 4 0 0 0-4-4H8a4 4 0 0 0-4 4v2m16 0v-2a4 4 0 0 0-3-4m-3-7a3.5 3.5 0 1 1-7 0 3.5 3.5 0 0 1 7 0Zm3-3a3.5 3.5 0 0 1 0 6',
    plus: 'M12 5v14M5 12h14',
    shop: 'M3 10l2-6h14l2 6M3 10a3 3 0 0 0 6 0 3 3 0 0 0 6 0 3 3 0 0 0 6 0M5 13v7h14v-7M10 20v-5h4v5',
    arrow: 'M5 12h14m-6-6 6 6-6 6',
    search: 'M21 21l-4-4M19 11a8 8 0 1 1-16 0 8 8 0 0 1 16 0Z',
    pin: 'M20 10c0 5-8 11-8 11S4 15 4 10a8 8 0 1 1 16 0ZM15 10a3 3 0 1 1-6 0 3 3 0 0 1 6 0Z',
  };
  return <svg className="icon" aria-hidden="true" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.7" strokeLinecap="round" strokeLinejoin="round"><path d={paths[name]} /></svg>;
}
