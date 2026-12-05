<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref } from 'vue'
import {
  PlatformApiError,
  requestCkerpTenantRegistration,
  type PlatformCkerpTenantRegistration
} from '../../api/platformApi'
import { useAuthSessionStore } from '../../stores/authSession'

const props = defineProps<{ tenantId: string }>()
const auth = useAuthSessionStore()
const visible = ref(false)
const operation = ref<'GET' | 'PUT' | null>(null)
const registration = ref<PlatformCkerpTenantRegistration | null>(null)
const error = ref<{ kind: 'conflict' | 'invalid' | 'unavailable'; retry: 'GET' | 'PUT' } | null>(null)
let disposed = false

onMounted(() => { void updateRegistration('GET') })
onBeforeUnmount(() => { disposed = true })

async function updateRegistration(method: 'GET' | 'PUT'): Promise<void> {
  if (operation.value) return

  operation.value = method
  try {
    const result = await requestCkerpTenantRegistration(props.tenantId, method)
    if (disposed) return
    if (!result || (result.state !== 'REGISTERED' && result.state !== 'UNREGISTERED') ||
        !result.tenantCode || !result.tenantName || (method === 'PUT' && result.state !== 'REGISTERED')) {
      throw new Error('Unexpected CKERP registration response')
    }
    registration.value = result
    error.value = null
    visible.value = true
  } catch (failure) {
    if (disposed) return
    registration.value = null
    if (failure instanceof PlatformApiError) {
      const code = failure.response.error.code
      if (failure.status === 401) {
        visible.value = false
        auth.clear()
        return
      }
      if (failure.status === 403 || code === 'CKERP_REGISTRATION_DISABLED' || code === 'FORBIDDEN') {
        visible.value = false
        return
      }
      if (code === 'CKERP_REGISTRATION_CONFLICT' || code === 'CKERP_REGISTRATION_INVALID') {
        visible.value = true
        error.value = {
          kind: code === 'CKERP_REGISTRATION_CONFLICT' ? 'conflict' : 'invalid',
          retry: 'GET'
        }
        return
      }
    }
    visible.value = true
    error.value = { kind: 'unavailable', retry: method }
  } finally {
    operation.value = null
  }
}
</script>

<template>
  <section
    v-if="visible"
    class="registration-panel"
    aria-labelledby="ckerp-registration-title"
    :aria-busy="operation !== null"
  >
    <div class="registration-summary">
      <h2 id="ckerp-registration-title">{{ $t('platform.tenants.ckerpRegistration.title') }}</h2>
      <p>{{ $t('platform.tenants.ckerpRegistration.description') }}</p>
      <div role="status" class="registration-status">
        <p v-if="operation">{{ $t('common.actions.loading') }}</p>
        <p v-else-if="registration">
          <strong>{{ $t(`platform.tenants.ckerpRegistration.${registration.state === 'REGISTERED' ? 'registered' : 'unregistered'}`) }}</strong>
          <span>{{ $t('platform.tenants.ckerpRegistration.tenantIdentity', { code: registration.tenantCode, name: registration.tenantName }) }}</span>
        </p>
      </div>
      <p v-if="error && !operation" class="registration-error" role="alert">
        {{ $t(`platform.tenants.ckerpRegistration.${error.kind}`) }}
      </p>
    </div>

    <button
      v-if="registration?.state === 'UNREGISTERED'"
      class="primary-button"
      type="button"
      :disabled="operation !== null"
      @click="updateRegistration('PUT')"
    >
      {{ $t('platform.tenants.ckerpRegistration.register') }}
    </button>
    <button
      v-else-if="error?.retry"
      class="primary-button"
      type="button"
      :disabled="operation !== null"
      @click="updateRegistration(error.retry)"
    >
      {{ $t(`platform.tenants.ckerpRegistration.${error.retry === 'PUT' ? 'retryRegistration' : 'retryCheck'}`) }}
    </button>
  </section>
</template>

<style scoped>
.registration-panel {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 14px;
  margin-bottom: 18px;
  padding: 16px;
  border: 1px solid #dbe3ea;
  border-radius: 8px;
  background: #fff;
}

.registration-summary {
  display: grid;
  min-width: 0;
  gap: 6px;
  overflow-wrap: anywhere;
}

.registration-summary h2 {
  margin: 0;
  color: #0f172a;
  font-size: 20px;
}

.registration-summary p {
  margin: 0;
  color: #475569;
  font-size: 14px;
}

.registration-status p {
  display: flex;
  flex-wrap: wrap;
  gap: 4px 12px;
}

.registration-summary .registration-error {
  color: #991b1b;
}

.primary-button {
  min-height: 38px;
  border: 0;
  border-radius: 6px;
  padding: 0 18px;
  color: #fff;
  background: #0f766e;
  font: inherit;
  font-weight: 800;
  cursor: pointer;
}

.primary-button:disabled {
  opacity: 0.55;
  cursor: default;
}
</style>
