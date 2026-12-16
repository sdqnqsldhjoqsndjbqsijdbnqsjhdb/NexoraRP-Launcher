'use strict';

function fallbackContent() {
  return {
    news: [],
    links: {
      discord: 'https://discord.nexora-rp.eu',
      website: 'https://nexora-rp.eu',
      rules: 'https://nexora-rp.eu/reglement',
      map: 'https://nexora-rp.eu/carte'
    },
    announcement: null,
    offlineFallback: true
  };
}

module.exports = { fallbackContent };
