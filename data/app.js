(function() {
    'use strict';

    const API = {
        ON: '/on',
        OFF: '/off',
        STATE: '/state'
    };

    const SELECTORS = {
        statusDot: '#statusDot',
        statusText: '#statusText',
        relayStatus: '#relayStatus',
        statusIndicator: '#statusIndicator',
        statusLabel: '#statusLabel',
        statusDetail: '#statusDetail',
        btnOn: '#btnOn',
        btnOff: '#btnOff',
        deviceIp: '#deviceIp',
        firmwareVersion: '#firmwareVersion'
    };

    const STATE = {
        ONLINE: 'online',
        OFFLINE: 'offline',
        RELAY_ON: 'ON',
        RELAY_OFF: 'OFF'
    };

    const TIMINGS = {
        POLL_INTERVAL: 3000,
        CONNECTION_TIMEOUT: 10000,
        TOAST_DURATION: 3000
    };

    let pollTimer = null;
    let connectionTimer = null;
    let isOnline = false;
    let currentRelayState = null;

    const elements = {};

    function initElements() {
        Object.keys(SELECTORS).forEach(key => {
            elements[key] = document.querySelector(SELECTORS[key]);
        });
    }

    function showToast(message, type = 'info') {
        const existing = document.querySelector('.toast');
        if (existing) existing.remove();

        const toast = document.createElement('div');
        toast.className = `toast toast-${type}`;
        toast.textContent = message;
        toast.setAttribute('role', 'alert');
        toast.setAttribute('aria-live', 'polite');

        const styles = {
            position: 'fixed',
            bottom: '24px',
            left: '50%',
            transform: 'translateX(-50%) translateY(100px)',
            padding: '12px 24px',
            borderRadius: '10px',
            fontSize: '0.875rem',
            fontWeight: '500',
            fontFamily: 'inherit',
            zIndex: '1000',
            opacity: '0',
            transition: 'all 200ms ease',
            boxShadow: '0 8px 24px rgba(0,0,0,0.3)',
            maxWidth: '90vw',
            textAlign: 'center'
        };

        const colors = {
            success: { background: '#00d4aa', color: '#051a14' },
            error: { background: '#ff4d6a', color: '#ffffff' },
            info: { background: '#1a1f2e', color: '#e8eaed', border: '1px solid #2a3042' }
        };

        Object.assign(toast.style, styles);
        Object.assign(toast.style, colors[type] || colors.info);

        document.body.appendChild(toast);

        requestAnimationFrame(() => {
            toast.style.opacity = '1';
            toast.style.transform = 'translateX(-50%) translateY(0)';
        });

        setTimeout(() => {
            toast.style.opacity = '0';
            toast.style.transform = 'translateX(-50%) translateY(100px)';
            setTimeout(() => toast.remove(), 200);
        }, TIMINGS.TOAST_DURATION);
    }

    function setConnectionStatus(online) {
        isOnline = online;
        const dot = elements.statusDot;
        const text = elements.statusText;
        const relayStatus = elements.relayStatus;

        if (!dot || !text) return;

        if (online) {
            dot.classList.add('connected');
            dot.classList.remove('disconnected');
            text.textContent = 'Connected';
            text.style.color = 'var(--accent)';
            relayStatus?.classList.add('online');
        } else {
            dot.classList.add('disconnected');
            dot.classList.remove('connected');
            text.textContent = 'Disconnected';
            text.style.color = 'var(--danger)';
            relayStatus?.classList.remove('online');
        }

        updateButtonStates();
    }

    function setRelayState(state) {
        currentRelayState = state;
        const indicator = elements.statusIndicator;
        const label = elements.statusLabel;
        const detail = elements.statusDetail;
        const relayStatus = elements.relayStatus;

        if (!indicator || !label || !detail || !relayStatus) return;

        relayStatus.classList.remove('on', 'off');

        if (state === STATE.RELAY_ON) {
            relayStatus.classList.add('on');
            label.textContent = 'ON';
            detail.textContent = 'Relay is activated';
        } else if (state === STATE.RELAY_OFF) {
            relayStatus.classList.add('off');
            label.textContent = 'OFF';
            detail.textContent = 'Relay is deactivated';
        } else {
            label.textContent = 'Unknown';
            detail.textContent = 'State unavailable';
        }

        updateButtonStates();
    }

    function updateButtonStates() {
        const btnOn = elements.btnOn;
        const btnOff = elements.btnOff;

        if (!btnOn || !btnOff) return;

        const disabled = !isOnline;

        btnOn.disabled = disabled || currentRelayState === STATE.RELAY_ON;
        btnOff.disabled = disabled || currentRelayState === STATE.RELAY_OFF;

        if (disabled) {
            btnOn.style.opacity = '0.5';
            btnOff.style.opacity = '0.5';
        } else {
            btnOn.style.opacity = currentRelayState === STATE.RELAY_ON ? '0.6' : '1';
            btnOff.style.opacity = currentRelayState === STATE.RELAY_OFF ? '0.6' : '1';
        }
    }

    async function fetchState() {
        try {
            const response = await fetch(API.STATE, {
                method: 'GET',
                cache: 'no-cache',
                headers: { 'Accept': 'text/plain' }
            });

            if (response.ok) {
                const text = await response.text();
                const state = text.trim().toUpperCase();
                if (state === STATE.RELAY_ON || state === STATE.RELAY_OFF) {
                    setRelayState(state);
                }
                setConnectionStatus(true);
                resetConnectionTimer();
            } else {
                throw new Error(`HTTP ${response.status}`);
            }
        } catch (error) {
            console.warn('State fetch failed:', error.message);
            setConnectionStatus(false);
        }
    }

    async function sendCommand(endpoint, actionName) {
        const btn = elements[actionName === 'ON' ? 'btnOn' : 'btnOff'];
        const originalText = btn?.querySelector('.btn-text')?.textContent;

        if (btn) {
            btn.disabled = true;
            const btnText = btn.querySelector('.btn-text');
            if (btnText) btnText.textContent = 'Sending...';
        }

        try {
            const response = await fetch(endpoint, {
                method: 'GET',
                cache: 'no-cache'
            });

            if (response.ok) {
                const result = await response.text();
                const state = result.trim().toUpperCase();
                if (state === STATE.RELAY_ON || state === STATE.RELAY_OFF) {
                    setRelayState(state);
                }
                showToast(`${actionName} command sent`, 'success');
            } else {
                throw new Error(`HTTP ${response.status}`);
            }
        } catch (error) {
            console.error(`${actionName} command failed:`, error.message);
            showToast(`Failed to send ${actionName} command`, 'error');
        } finally {
            if (btn) {
                const btnText = btn.querySelector('.btn-text');
                if (btnText) btnText.textContent = originalText;
                updateButtonStates();
            }
        }
    }

    function resetConnectionTimer() {
        clearTimeout(connectionTimer);
        connectionTimer = setTimeout(() => {
            if (isOnline) {
                setConnectionStatus(false);
            }
        }, TIMINGS.CONNECTION_TIMEOUT);
    }

    function startPolling() {
        fetchState();
        pollTimer = setInterval(fetchState, TIMINGS.POLL_INTERVAL);
    }

    function stopPolling() {
        clearInterval(pollTimer);
        clearTimeout(connectionTimer);
        pollTimer = null;
        connectionTimer = null;
    }

    function bindEvents() {
        const btnOn = elements.btnOn;
        const btnOff = elements.btnOff;

        if (btnOn) {
            btnOn.addEventListener('click', () => sendCommand(API.ON, 'ON'));
        }

        if (btnOff) {
            btnOff.addEventListener('click', () => sendCommand(API.OFF, 'OFF'));
        }

        window.addEventListener('online', () => {
            setConnectionStatus(true);
            fetchState();
        });

        window.addEventListener('offline', () => {
            setConnectionStatus(false);
        });

        document.addEventListener('visibilitychange', () => {
            if (document.visibilityState === 'visible') {
                fetchState();
            }
        });
    }

    function setDeviceInfo() {
        if (elements.deviceIp) {
            const ip = window.location.hostname;
            elements.deviceIp.textContent = ip || '—';
        }
    }

    function init() {
        initElements();
        setDeviceInfo();
        bindEvents();
        startPolling();

        console.log('Relay Control initialized');
    }

    if (document.readyState === 'loading') {
        document.addEventListener('DOMContentLoaded', init);
    } else {
        init();
    }
})();