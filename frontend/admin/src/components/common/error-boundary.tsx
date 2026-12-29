import { Component } from 'react'
import type { ErrorInfo, ReactNode } from 'react'
import { AlertTriangle, Home, RotateCcw } from 'lucide-react'
import { Button } from '@/components/ui/button'

interface ErrorBoundaryProps {
  children: ReactNode
}

interface ErrorBoundaryState {
  hasError: boolean
  message: string
}

export class ErrorBoundary extends Component<ErrorBoundaryProps, ErrorBoundaryState> {
  state: ErrorBoundaryState = { hasError: false, message: '' }

  static getDerivedStateFromError(error: Error): ErrorBoundaryState {
    return {
      hasError: true,
      message: error.message || '页面渲染出现意外错误',
    }
  }

  componentDidCatch(_error: Error, _info: ErrorInfo): void {
    // Error details are captured in state for user recovery UI.
  }

  private handleReload = () => {
    this.setState({ hasError: false, message: '' })
    window.location.reload()
  }

  private handleGoHome = () => {
    this.setState({ hasError: false, message: '' })
    window.location.assign('/')
  }

  render() {
    if (!this.state.hasError) {
      return this.props.children
    }
    return (
      <div className="flex min-h-[60vh] items-center justify-center p-6">
        <div
          role="alert"
          className="apple-hairline w-full max-w-md rounded-[20px] bg-card p-6 text-center shadow-xs"
        >
          <div className="mx-auto flex size-11 items-center justify-center rounded-full bg-(--status-danger-bg) text-(--status-danger-fg)">
            <AlertTriangle className="size-5" strokeWidth={1.75} aria-hidden="true" />
          </div>
          <h1 className="mt-4 text-base font-semibold text-foreground">页面遇到意外问题</h1>
          <p className="mt-1.5 text-sm text-muted-foreground">{this.state.message}</p>
          <div className="mt-5 flex items-center justify-center gap-2.5">
            <Button type="button" variant="outline" onClick={this.handleGoHome}>
              <Home className="size-4" strokeWidth={1.75} />
              返回总览
            </Button>
            <Button type="button" onClick={this.handleReload}>
              <RotateCcw className="size-4" strokeWidth={1.75} />
              重新加载
            </Button>
          </div>
        </div>
      </div>
    )
  }
}
