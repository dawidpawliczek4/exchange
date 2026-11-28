import type { AxiosRequestConfig, AxiosResponse } from 'axios'
import { http } from './http'

export const httpMutator = <T>(
  config: AxiosRequestConfig,
  options?: AxiosRequestConfig,
): Promise<AxiosResponse<T>> => http({ ...config, ...options })
