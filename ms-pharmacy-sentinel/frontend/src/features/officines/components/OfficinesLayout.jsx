import React from 'react';
import SiteLayout from '../../../shared/layout/SiteLayout';
import PharmacyAdminLayout from '../../../shared/layout/PharmacyAdminLayout';
import { directory, publicDirectory } from '../paths';

export default function OfficinesLayout({ publicPage, ...props }) {
  if (!publicPage) return <PharmacyAdminLayout {...props} />;
  const navigation = <a className="nav-link" href={directory}>Administration</a>;
  return <SiteLayout {...props} navigation={navigation} home={publicDirectory} sectionLabel="Pharmacy Sentinel" />;
}
